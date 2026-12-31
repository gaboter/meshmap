@file:SuppressLint("MissingPermission")

package app.meshmap.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import java.util.UUID

/** Принимает соединения, которые открыли соседи. */
internal class LinkServer(
    private val me: Long,
    private val handler: Handler,
    private val journal: Journal,
    private val nextId: () -> Int,
    private val emit: (RadioEvent) -> Unit,
    private val onOpened: (Link) -> Unit,
    private val onClosed: (Link) -> Unit,
) {
    private var server: BluetoothGattServer? = null
    private val mtus = mutableMapOf<String, Int>()
    private val links = mutableMapOf<String, ServerLink>()

    fun open(context: Context, manager: BluetoothManager, service: UUID): Boolean {
        val server = manager.openGattServer(context, Callback()) ?: return false
        this.server = server
        return server.addService(Protocol.service(service))
    }

    fun close() {
        links.values.toList().forEach { it.close("радио остановлено") }
        mtus.clear()
        server?.close()
        server = null
    }

    private inner class ServerLink(override val id: Int, private val device: BluetoothDevice) : Link {
        val outbox = Outbox(::notify)

        override fun send(packet: ByteArray) = outbox.add(packet)

        override fun close(reason: String) {
            if (links.remove(device.address) == null) return
            journal.info(Part.Bluetooth, "link_down", "Соединение закрыто: $reason", "link" to id, "side" to "in")
            server?.cancelConnection(device)
            onClosed(this)
            emit(RadioEvent.LinkDown(id))
        }

        private fun notify(packet: ByteArray): Boolean {
            val server = server ?: return false
            val channel = server.services.firstNotNullOfOrNull { it.getCharacteristic(Protocol.CHANNEL) } ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(device, channel, false, packet) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                channel.value = packet
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(device, channel, false)
            }
        }
    }

    /** Ответы приходят из чужих потоков, поэтому сразу переносим их в свой. */
    private inner class Callback : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            handler.post {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    mtus.remove(device.address)
                    links[device.address]?.close("обрыв, код $status")
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            handler.post { mtus[device.address] = mtu }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) {
            handler.post {
                reply(device, requestId, responseNeeded)
                val subscribed = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (subscribed && device.address !in links) {
                    val link = ServerLink(nextId(), device)
                    links[device.address] = link
                    onOpened(link)
                    journal.info(Part.Bluetooth, "link_up", "Соединение готово", "link" to link.id, "side" to "in")
                    val mtu = mtus[device.address] ?: Protocol.DEFAULT_MTU
                    emit(RadioEvent.LinkUp(link.id, outgoing = false, mtu = Air.payloadSize(mtu)))
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) {
            handler.post {
                reply(device, requestId, responseNeeded)
                links[device.address]?.let { emit(RadioEvent.Packet(it.id, value)) }
            }
        }

        /** Читают здесь только номер игрока. */
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic,
        ) {
            handler.post {
                val rest = Air.numberBytes(me).drop(offset).toByteArray()
                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, rest)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            handler.post { links[device.address]?.outbox?.sent() }
        }

        private fun reply(device: BluetoothDevice, requestId: Int, needed: Boolean) {
            if (needed) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }
    }
}
