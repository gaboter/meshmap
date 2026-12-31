@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import platform.CoreBluetooth.CBATTRequest
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBAdvertisementDataManufacturerDataKey
import platform.CoreBluetooth.CBCentral
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationAllowedAlways
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateResetting
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBPeripheralManagerDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create

/** Bluetooth Low Energy. Телефон одновременно и показывает себя, и ищет, и принимает, и подключается. */
public class AppleRadio(private val journal: Journal) : Radio {

    private class Session(
        val service: CBUUID,
        val me: Long,
        val beacon: Beacon,
        val lookout: Lookout,
        val strangers: Strangers,
        val server: LinkServer,
    )

    /** Все изменяемые поля ниже трогает только эта очередь, в неё же отвечает система. */
    private val queue = dispatch_queue_create("app.meshmap.radio", null)

    /** Система держит их слабыми ссылками, поэтому хранить их должны мы. */
    private val centralEvents = CentralEvents()
    private val peripheralEvents = PeripheralEvents()

    /** Появляются только со [start]: их создание показывает вопрос о разрешении. */
    private var central: CBCentralManager? = null
    private var peripheral: CBPeripheralManager? = null

    private var wanted: Pair<CBUUID, Long>? = null
    private var session: Session? = null
    private var hidden = false
    private var lastId = 0
    private val devices = mutableMapOf<Long, CBPeripheral>()
    private val dials = mutableMapOf<String, Dial>()
    private val links = mutableMapOf<Int, Link>()

    private val stateFlow = MutableStateFlow(readState())
    private val outgoing = Channel<RadioEvent>(Channel.UNLIMITED)

    override val state: StateFlow<RadioState> = stateFlow
    override val events: Flow<RadioEvent> = outgoing.receiveAsFlow()

    init {
        watchScreen(UIApplicationDidEnterBackgroundNotification, hidden = true)
        watchScreen(UIApplicationWillEnterForegroundNotification, hidden = false)
    }

    override fun start(service: String, me: Long): Unit = onRadioQueue {
        wanted = CBUUID.UUIDWithString(service) to me
        if (central == null) {
            central = CBCentralManager(centralEvents, queue)
            peripheral = CBPeripheralManager(peripheralEvents, queue)
        }
        update()
    }

    override fun stop(): Unit = onRadioQueue {
        wanted = null
        update()
    }

    override fun refresh(): Unit = onRadioQueue { update() }

    override fun connect(peer: Long): Unit = onRadioQueue {
        val session = session
        val device = devices[peer]
        if (session == null || device == null || device.key in dials) {
            emit(RadioEvent.ConnectFailed(peer))
        } else {
            val link = ClientLink(
                nextId(), peer, device, queue, journal, ::emit,
                onClosed = { dials.remove(device.key); forget(it) },
                dialTo = { to, caller -> dial(session, to, CBUUID.UUIDWithString(Air.CHANNEL), caller) },
            )
            links[link.id] = link
            link.open()
        }
    }

    override fun disconnect(link: Int): Unit = onRadioQueue { links[link]?.close("так решило ядро") }

    override fun send(link: Int, packet: ByteArray): Unit = onRadioQueue { links[link]?.send(packet) }

    /** Приводит радио к тому, что нужно сейчас: Bluetooth могли выключить или запретить. */
    private fun update() {
        stateFlow.value = readState()
        val wanted = wanted.takeIf { isPowered() }
        if (session?.let { it.service to it.me } == wanted) return
        shutDown()
        if (wanted != null) launch(wanted.first, wanted.second)
    }

    private fun launch(service: CBUUID, me: Long) {
        val central = central ?: return
        val peripheral = peripheral ?: return
        val server = LinkServer(peripheral, journal, ::nextId, ::emit, onOpened = { links[it.id] = it }, onClosed = ::forget)
        val strangers = Strangers(
            dialTo = { to, caller -> dial(session, to, CBUUID.UUIDWithString(Air.NUMBER), caller) },
            onEnded = { dials.remove(it.device.key) },
            onKnown = { device, number -> report(device, number, rssi = null) },
        )
        session = Session(service, me, Beacon(peripheral, journal), Lookout(central, queue, service), strangers, server).apply {
            // Показывать себя начнём, когда iOS добавит сервис.
            server.open(service, me)
            lookout.setHidden(hidden)
            lookout.start()
        }
    }

    private fun shutDown() {
        val session = session ?: return
        this.session = null
        session.lookout.stop()
        session.beacon.stop()
        session.strangers.stop()
        links.values.toList().forEach { it.close("радио остановлено") }
        session.server.close()
        devices.clear()
        dials.clear()
    }

    private fun dial(session: Session?, to: CBPeripheral, characteristic: CBUUID, caller: Dial.Caller): Dial =
        Dial(checkNotNull(central), to, checkNotNull(session).service, characteristic, queue, caller).also { dials[to.key] = it }

    private fun onAdvertisement(device: CBPeripheral, data: Map<Any?, *>, rssi: Int) {
        val session = session ?: return
        val advertised = Air.peerOf(
            manufacturerData = (data[CBAdvertisementDataManufacturerDataKey] as? NSData)?.toByteArray()?.let(::playerData),
            name = data[CBAdvertisementDataLocalNameKey] as? String,
        )
        val number = session.strangers.numberOf(device, advertised)
        when {
            number != null -> report(device, number, rssi.takeIf { it < Air.NO_RSSI })
            // Общий физический канал: знакомство, закончившись, оборвало бы и готовое соединение.
            !session.server.isLinkedTo(device.key) -> session.strangers.meet(device)
        }
    }

    /** iOS отдаёт данные производителя вместе с его номером, младший байт впереди. */
    private fun playerData(data: ByteArray): ByteArray? {
        val company = Short.SIZE_BYTES
        val ours = data.size > company && (0 until company).all { data[it] == (Air.MANUFACTURER shr 8 * it).toByte() }
        return if (ours) data.copyOfRange(company, data.size) else null
    }

    private fun report(device: CBPeripheral, peer: Long, rssi: Int?) {
        val session = session ?: return
        if (peer == session.me) return
        devices[peer] = device
        if (session.lookout.isDue(peer)) emit(RadioEvent.PeerSeen(peer, rssi))
    }

    private fun forget(link: Link) {
        links.remove(link.id)
    }

    private fun nextId() = ++lastId

    private fun emit(event: RadioEvent) {
        outgoing.trySend(event)
    }

    private fun onRadioQueue(work: () -> Unit) = dispatch_async(queue, work)

    private fun watchScreen(change: String?, hidden: Boolean) {
        NSNotificationCenter.defaultCenter.addObserverForName(change, null, null) {
            onRadioQueue {
                this.hidden = hidden
                session?.lookout?.setHidden(hidden)
            }
        }
    }

    private fun isPowered() = central?.state == CBManagerStatePoweredOn && peripheral?.state == CBManagerStatePoweredOn

    /** Пока игрок не ответил на вопрос о разрешении, его нет, как и на Android. */
    private fun readState(): RadioState = when {
        CBManager.authorization != CBManagerAuthorizationAllowedAlways -> RadioState.Denied
        else -> when (central?.state) {
            CBManagerStateUnauthorized -> RadioState.Denied
            CBManagerStateUnsupported -> RadioState.Unsupported
            CBManagerStatePoweredOff, CBManagerStateResetting -> RadioState.Off
            else -> RadioState.Ready
        }
    }

    private inner class CentralEvents : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) = update()

        override fun centralManager(
            central: CBCentralManager,
            didDiscoverPeripheral: CBPeripheral,
            advertisementData: Map<Any?, *>,
            RSSI: NSNumber,
        ) = onAdvertisement(didDiscoverPeripheral, advertisementData, RSSI.intValue)

        override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
            dials[didConnectPeripheral.key]?.onConnected()
        }

        @ObjCSignatureOverride
        override fun centralManager(central: CBCentralManager, didFailToConnectPeripheral: CBPeripheral, error: NSError?) {
            dials[didFailToConnectPeripheral.key]?.lose(error.reason)
        }

        @ObjCSignatureOverride
        override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) {
            dials[didDisconnectPeripheral.key]?.lose(error.reason)
        }
    }

    private inner class PeripheralEvents : NSObject(), CBPeripheralManagerDelegateProtocol {
        override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) = update()

        override fun peripheralManager(peripheral: CBPeripheralManager, didAddService: CBService, error: NSError?) {
            if (error != null) {
                journal.warn(Part.Bluetooth, "server_failed", "Телефон не может принимать соединения", "code" to error.code)
            }
            session?.takeIf { it.service == didAddService.UUID }?.run { beacon.start(service, me) }
        }

        override fun peripheralManagerDidStartAdvertising(peripheral: CBPeripheralManager, error: NSError?) {
            session?.beacon?.onStarted(error)
        }

        @ObjCSignatureOverride
        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            central: CBCentral,
            didSubscribeToCharacteristic: CBCharacteristic,
        ) {
            session?.server?.onSubscribed(central)
        }

        @ObjCSignatureOverride
        override fun peripheralManager(
            peripheral: CBPeripheralManager,
            central: CBCentral,
            didUnsubscribeFromCharacteristic: CBCharacteristic,
        ) {
            session?.server?.onUnsubscribed(central)
        }

        override fun peripheralManager(peripheral: CBPeripheralManager, didReceiveWriteRequests: List<*>) {
            session?.server?.onWritten(didReceiveWriteRequests.filterIsInstance<CBATTRequest>())
        }

        override fun peripheralManagerIsReadyToUpdateSubscribers(peripheral: CBPeripheralManager) {
            session?.server?.onReady()
        }
    }
}
