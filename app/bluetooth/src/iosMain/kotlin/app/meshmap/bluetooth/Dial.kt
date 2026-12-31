@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_t

/**
 * Путь к соседу до нужной характеристики: соединение, поиск сервиса, поиск характеристики.
 *
 * iOS ждёт соседа сколько угодно, поэтому за временем следим сами.
 */
internal class Dial(
    private val central: CBCentralManager,
    val device: CBPeripheral,
    private val service: CBUUID,
    private val wanted: CBUUID,
    queue: dispatch_queue_t,
    private val caller: Caller,
) {
    /** Что происходит на том конце. */
    interface Caller {
        fun onFound(characteristic: CBCharacteristic)
        fun onSubscribed() = Unit
        fun onReceived(bytes: ByteArray)
        fun onWritten() = Unit
        fun onMeasured(rssi: Int) = Unit

        /** Связи больше нет или она не вышла. После этого вызова нужен [close]. */
        fun onLost(reason: String)
    }

    private var closed = false
    private val giveUp = Alarm(queue) { lose("не успели соединиться") }

    /** Система держит его слабой ссылкой, поэтому хранить его должны мы. */
    private val answers = Answers()

    fun open() {
        giveUp.set(SETUP_TIMEOUT_MS)
        device.delegate = answers
        central.connectPeripheral(device, null)
    }

    /** Всё получилось, дальше соединение живёт, сколько нужно. */
    fun settle() = giveUp.cancel()

    /** Просит разорвать соединение. Когда оно разорвётся, придёт [Caller.onLost]. */
    fun hangUp() {
        if (central.state == CBManagerStatePoweredOn) central.cancelPeripheralConnection(device)
    }

    fun close() {
        if (closed) return
        closed = true
        giveUp.cancel()
        device.delegate = null
        hangUp()
    }

    fun onConnected() = device.discoverServices(listOf(service))

    fun lose(reason: String) {
        if (!closed) caller.onLost(reason)
    }

    private inner class Answers : NSObject(), CBPeripheralDelegateProtocol {
        override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
            val found = peripheral.services?.firstNotNullOfOrNull { (it as? CBService)?.takeIf { it.UUID == service } }
                ?: return lose("нет нашего сервиса, код ${didDiscoverServices?.code ?: 0}")
            peripheral.discoverCharacteristics(listOf(wanted), found)
        }

        override fun peripheral(peripheral: CBPeripheral, didDiscoverCharacteristicsForService: CBService, error: NSError?) {
            val found = didDiscoverCharacteristicsForService.characteristics
                ?.firstNotNullOfOrNull { (it as? CBCharacteristic)?.takeIf { it.UUID == wanted } }
                ?: return lose("нет нашей характеристики, код ${error?.code ?: 0}")
            caller.onFound(found)
        }

        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didUpdateNotificationStateForCharacteristic: CBCharacteristic, error: NSError?) {
            if (error == null && didUpdateNotificationStateForCharacteristic.isNotifying) caller.onSubscribed()
            else lose("подписка не удалась, код ${error?.code ?: 0}")
        }

        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didUpdateValueForCharacteristic: CBCharacteristic, error: NSError?) {
            if (error == null) didUpdateValueForCharacteristic.value?.let { caller.onReceived(it.toByteArray()) }
        }

        /** iPhone не умеет разорвать чужое соединение и вместо этого не принимает пакеты, см. [LinkServer]. */
        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didWriteValueForCharacteristic: CBCharacteristic, error: NSError?) {
            if (error == null) caller.onWritten() else lose("сосед не принял пакет, код ${error.code}")
        }

        override fun peripheral(peripheral: CBPeripheral, didReadRSSI: NSNumber, error: NSError?) {
            if (error == null && didReadRSSI.intValue < Air.NO_RSSI) caller.onMeasured(didReadRSSI.intValue)
        }

        override fun peripheral(peripheral: CBPeripheral, didModifyServices: List<*>) {
            if (didModifyServices.any { (it as? CBService)?.UUID == service }) lose("сосед выключил связь")
        }
    }

    private companion object {
        const val SETUP_TIMEOUT_MS = 20_000L
    }
}
