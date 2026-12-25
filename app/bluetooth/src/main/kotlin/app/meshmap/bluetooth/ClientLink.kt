@file:SuppressLint("MissingPermission")

package app.meshmap.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import java.util.UUID

/** Соединение, которое открыли мы. Все методы и ответы идут в потоке [handler]. */
internal class ClientLink(
    override val id: Int,
    private val peer: Long,
    private val service: UUID,
    private val handler: Handler,
    private val journal: Journal,
    private val emit: (RadioEvent) -> Unit,
    private val onClosed: (ClientLink) -> Unit,
) : Link {

    private var gatt: BluetoothGatt? = null
    private var channel: BluetoothGattCharacteristic? = null
    private var mtu = Protocol.DEFAULT_MTU
    private var up = false
    private var closed = false
    private val outbox = Outbox(::write)

    private val giveUp = Runnable { close("не успели соединиться") }
    private val measure = object : Runnable {
        override fun run() {
            gatt?.readRemoteRssi()
            handler.postDelayed(this, RSSI_EVERY_MS)
        }
    }

    fun open(context: Context, device: BluetoothDevice) {
        handler.postDelayed(giveUp, SETUP_TIMEOUT_MS)
        gatt = device.connectGatt(context, false, Callback(), BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler)
        if (gatt == null) close("Android отказал")
    }

    override fun send(packet: ByteArray) = outbox.add(packet)

    override fun close(reason: String) {
        if (closed) return
        closed = true
        journal.info(Part.Bluetooth, "link_down", "Соединение закрыто: $reason", "link" to id, "side" to "out")
        handler.removeCallbacks(giveUp)
        handler.removeCallbacks(measure)
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        onClosed(this)
        emit(if (up) RadioEvent.LinkDown(id) else RadioEvent.ConnectFailed(peer))
    }

    private fun write(packet: ByteArray): Boolean {
        val gatt = gatt ?: return false
        val channel = channel ?: return false
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(channel, packet, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            channel.run {
                writeType = type
                value = packet
                gatt.writeCharacteristic(this)
            }
        }
    }

    private fun subscribe(gatt: BluetoothGatt): Boolean {
        val channel = gatt.getService(service)?.getCharacteristic(Protocol.CHANNEL) ?: return false
        val switch = channel.getDescriptor(Protocol.NOTIFICATIONS_SWITCH) ?: return false
        this.channel = channel
        gatt.setCharacteristicNotification(channel, true)
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(switch, on) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            switch.run {
                value = on
                gatt.writeDescriptor(this)
            }
        }
    }

    /** Порядок: соединение, размер пакета, поиск сервиса, подписка. После неё канал готов. */
    private inner class Callback : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val connected = status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED
            if (!connected) return close("обрыв, код $status")
            if (!gatt.requestMtu(Protocol.REQUESTED_MTU)) close("размер пакета не запросился")
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (up) return
            if (status == BluetoothGatt.GATT_SUCCESS) this@ClientLink.mtu = mtu
            if (!gatt.discoverServices()) close("поиск сервиса не начался")
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!subscribe(gatt)) close("нет нашего сервиса, код $status")
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return close("подписка не удалась, код $status")
            handler.removeCallbacks(giveUp)
            up = true
            journal.info(Part.Bluetooth, "link_up", "Соединение готово", "link" to id, "side" to "out")
            emit(RadioEvent.LinkUp(id, outgoing = true, mtu = Protocol.payloadSize(mtu)))
            handler.postDelayed(measure, FIRST_RSSI_MS)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, written: BluetoothGattCharacteristic, status: Int) =
            outbox.sent()

        override fun onCharacteristicChanged(gatt: BluetoothGatt, changed: BluetoothGattCharacteristic, value: ByteArray) =
            emit(RadioEvent.Packet(id, value))

        @Deprecated("Вызывается до Android 13")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, changed: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                emit(RadioEvent.Packet(id, changed.value.copyOf()))
            }
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) emit(RadioEvent.LinkRssi(id, rssi))
        }
    }

    private companion object {
        const val SETUP_TIMEOUT_MS = 20_000L
        const val FIRST_RSSI_MS = 1_000L
        const val RSSI_EVERY_MS = 10_000L
    }
}
