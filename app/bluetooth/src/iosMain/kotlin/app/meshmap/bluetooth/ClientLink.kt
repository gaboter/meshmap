@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBPeripheral
import platform.darwin.dispatch_queue_t

/** Соединение, которое открыли мы. */
internal class ClientLink(
    override val id: Int,
    private val peer: Long,
    private val device: CBPeripheral,
    queue: dispatch_queue_t,
    private val journal: Journal,
    private val emit: (RadioEvent) -> Unit,
    private val onClosed: (ClientLink) -> Unit,
    dialTo: (CBPeripheral, Dial.Caller) -> Dial,
) : Link, Dial.Caller {

    private var channel: CBCharacteristic? = null
    private var up = false
    private var closed = false
    private val outbox = Outbox(::write)
    private val dial = dialTo(device, this)
    private val measure = Alarm(queue, ::measureSignal)

    fun open() = dial.open()

    override fun send(packet: ByteArray) = outbox.add(packet)

    override fun close(reason: String) {
        if (closed) return
        closed = true
        journal.info(Part.Bluetooth, "link_down", "Соединение закрыто: $reason", "link" to id, "side" to "out")
        measure.cancel()
        dial.close()
        onClosed(this)
        emit(if (up) RadioEvent.LinkDown(id) else RadioEvent.ConnectFailed(peer))
    }

    override fun onFound(characteristic: CBCharacteristic) {
        channel = characteristic
        device.setNotifyValue(true, characteristic)
    }

    override fun onSubscribed() {
        if (up) return
        dial.settle()
        up = true
        journal.info(Part.Bluetooth, "link_up", "Соединение готово", "link" to id, "side" to "out")
        emit(RadioEvent.LinkUp(id, outgoing = true, mtu = packetSize()))
        measure.set(FIRST_RSSI_MS)
    }

    override fun onReceived(bytes: ByteArray) = emit(RadioEvent.Packet(id, bytes))

    override fun onWritten() = outbox.sent()

    override fun onMeasured(rssi: Int) = emit(RadioEvent.LinkRssi(id, rssi))

    override fun onLost(reason: String) = close(reason)

    private fun write(packet: ByteArray): Boolean {
        val channel = channel?.takeUnless { closed } ?: return false
        device.writeValue(packet.toNSData(), channel, CBCharacteristicWriteWithResponse)
        return true
    }

    /**
     * Сколько влезает в один пакет. Для записи с ответом iOS называет больше, но длинное делит на части,
     * а собирать их Android-версия не умеет. Поэтому спрашиваем про запись без ответа: заголовок у неё такой же.
     */
    private fun packetSize() =
        device.maximumWriteValueLengthForType(CBCharacteristicWriteWithoutResponse).toInt().coerceAtMost(Air.MAX_ATTRIBUTE)

    private fun measureSignal() {
        device.readRSSI()
        measure.set(RSSI_EVERY_MS)
    }

    private companion object {
        const val FIRST_RSSI_MS = 1_000L
        const val RSSI_EVERY_MS = 10_000L
    }
}
