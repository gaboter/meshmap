package app.meshmap.bluetooth

import android.Manifest.permission
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.UUID

/** Bluetooth Low Energy. Телефон одновременно и показывает себя, и ищет, и принимает, и подключается. */
class BleRadio(private val context: Context, private val journal: Journal) : Radio {

    private class Session(val service: UUID, val me: Long, val beacon: Beacon, val lookout: Lookout, val server: LinkServer)

    /** Все изменяемые поля ниже трогает только этот поток. */
    private val handler = Handler(HandlerThread("meshmap-radio").apply { start() }.looper)
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? = manager?.adapter

    private var wanted: Pair<UUID, Long>? = null
    private var session: Session? = null
    private var lastId = 0
    private val devices = mutableMapOf<Long, BluetoothDevice>()
    private val links = mutableMapOf<Int, Link>()

    private val stateFlow = MutableStateFlow(readState())
    private val outgoing = Channel<RadioEvent>(Channel.UNLIMITED)

    override val state: StateFlow<RadioState> = stateFlow
    override val events: Flow<RadioEvent> = outgoing.receiveAsFlow()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun start(service: String, me: Long) = onRadioThread {
        wanted = UUID.fromString(service) to me
        update()
    }

    override fun stop() = onRadioThread {
        wanted = null
        update()
    }

    override fun refresh() = onRadioThread { update() }

    override fun connect(peer: Long) = onRadioThread {
        val session = session
        val device = devices[peer]
        if (session == null || device == null) {
            emit(RadioEvent.ConnectFailed(peer))
        } else {
            val link = ClientLink(nextId(), peer, session.service, handler, journal, ::emit, onClosed = { forget(it) })
            remember(link)
            link.open(context, device)
        }
    }

    override fun disconnect(link: Int) = onRadioThread { links[link]?.close("так решило ядро") }

    override fun send(link: Int, packet: ByteArray) = onRadioThread { links[link]?.send(packet) }

    /** Приводит радио к тому, что нужно сейчас: Bluetooth могли выключить или запретить. */
    private fun update() {
        stateFlow.value = readState()
        val wanted = wanted.takeIf { stateFlow.value == RadioState.Ready }
        if (session?.let { it.service to it.me } == wanted) return
        shutDown()
        if (wanted != null) launch(wanted.first, wanted.second)
    }

    private fun launch(service: UUID, me: Long) {
        val manager = manager ?: return
        val adapter = adapter ?: return
        val server = LinkServer(me, handler, journal, ::nextId, ::emit, onOpened = ::remember, onClosed = ::forget)
        val lookout = Lookout(adapter, handler, journal) { peer, device, rssi ->
            if (peer != me) {
                devices[peer] = device
                emit(RadioEvent.PeerSeen(peer, rssi))
            }
        }
        session = Session(service, me, Beacon(adapter, journal), lookout, server).apply {
            if (!server.open(context, manager, service)) {
                journal.warn(Part.Bluetooth, "server_failed", "Телефон не может принимать соединения")
            }
            beacon.start(service, me)
            lookout.setAlone(true)
            lookout.start(service)
        }
    }

    private fun shutDown() {
        val session = session ?: return
        this.session = null
        session.lookout.stop()
        session.beacon.stop()
        links.values.toList().forEach { it.close("радио остановлено") }
        session.server.close()
        devices.clear()
    }

    private fun remember(link: Link) {
        links[link.id] = link
        session?.lookout?.setAlone(false)
    }

    private fun forget(link: Link) {
        links.remove(link.id)
        session?.lookout?.setAlone(links.isEmpty())
    }

    private fun nextId() = ++lastId

    private fun emit(event: RadioEvent) {
        outgoing.trySend(event)
    }

    private fun onRadioThread(work: () -> Unit) {
        handler.post(work)
    }

    private fun readState(): RadioState = when {
        adapter == null -> RadioState.Unsupported
        requiredPermissions.any { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED } ->
            RadioState.Denied
        !adapter.isEnabled -> RadioState.Off
        else -> RadioState.Ready
    }

    companion object {
        /** До Android 12 поиск по Bluetooth считался доступом к геопозиции. */
        val requiredPermissions: List<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(permission.BLUETOOTH_SCAN, permission.BLUETOOTH_ADVERTISE, permission.BLUETOOTH_CONNECT)
            } else {
                listOf(permission.ACCESS_FINE_LOCATION)
            }
    }
}
