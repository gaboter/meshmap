@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreBluetooth.CBATTErrorSuccess
import platform.CoreBluetooth.CBATTErrorWriteNotPermitted
import platform.CoreBluetooth.CBATTRequest
import platform.CoreBluetooth.CBAttributePermissionsReadable
import platform.CoreBluetooth.CBAttributePermissionsWriteable
import platform.CoreBluetooth.CBCentral
import platform.CoreBluetooth.CBCharacteristicPropertyNotify
import platform.CoreBluetooth.CBCharacteristicPropertyRead
import platform.CoreBluetooth.CBCharacteristicPropertyWrite
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBMutableCharacteristic
import platform.CoreBluetooth.CBMutableService
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData

/** Принимает соединения, которые открыли соседи. */
internal class LinkServer(
    private val manager: CBPeripheralManager,
    private val journal: Journal,
    private val nextId: () -> Int,
    private val emit: (RadioEvent) -> Unit,
    private val onOpened: (Link) -> Unit,
    private val onClosed: (Link) -> Unit,
) {
    private val channel = CBMutableCharacteristic(
        CBUUID.UUIDWithString(Air.CHANNEL),
        CBCharacteristicPropertyWrite or CBCharacteristicPropertyNotify,
        null,
        CBAttributePermissionsWriteable,
    )
    private val links = mutableMapOf<String, ServerLink>()

    fun open(service: CBUUID, me: Long) {
        // Значение известно заранее, поэтому на чтение iOS отвечает сама.
        val number = CBMutableCharacteristic(
            CBUUID.UUIDWithString(Air.NUMBER),
            CBCharacteristicPropertyRead,
            Air.numberBytes(me).toNSData(),
            CBAttributePermissionsReadable,
        )
        manager.removeAllServices()
        manager.addService(CBMutableService(service, true).apply { setCharacteristics(listOf(channel, number)) })
    }

    fun close() {
        links.values.toList().forEach { it.close("радио остановлено") }
        if (manager.state == CBManagerStatePoweredOn) manager.removeAllServices()
    }

    fun isLinkedTo(key: String): Boolean = key in links

    fun onSubscribed(central: CBCentral) {
        // Об уходе соседа iOS могла и не сказать.
        links[central.key]?.close("сосед подключился заново")
        val link = ServerLink(nextId(), central)
        links[central.key] = link
        onOpened(link)
        journal.info(Part.Bluetooth, "link_up", "Соединение готово", "link" to link.id, "side" to "in")
        val mtu = central.maximumUpdateValueLength.toInt().coerceAtMost(Air.MAX_ATTRIBUTE)
        emit(RadioEvent.LinkUp(link.id, outgoing = false, mtu = mtu))
    }

    fun onUnsubscribed(central: CBCentral) {
        links[central.key]?.close("обрыв")
    }

    /** На всю пачку нужен один ответ, на первый запрос. */
    fun onWritten(requests: List<CBATTRequest>) {
        val first = requests.firstOrNull() ?: return
        val link = links[first.central.key]
        manager.respondToRequest(first, if (link == null) CBATTErrorWriteNotPermitted else CBATTErrorSuccess)
        if (link == null) return
        joinParts(requests.map { it.offset.toInt() to (it.value?.toByteArray() ?: ByteArray(0)) })
            .forEach { emit(RadioEvent.Packet(link.id, it)) }
    }

    /** В очереди iOS снова есть место. */
    fun onReady() = links.values.forEach(ServerLink::flush)

    private inner class ServerLink(override val id: Int, private val central: CBCentral) : Link {
        private val waiting = ArrayDeque<NSData>()

        override fun send(packet: ByteArray) {
            if (waiting.size < Outbox.CAPACITY) waiting.addLast(packet.toNSData())
            flush()
        }

        fun flush() {
            while (waiting.isNotEmpty() && manager.updateValue(waiting.first(), channel, listOf(central))) waiting.removeFirst()
        }

        /**
         * Разорвать чужое соединение iOS не даёт, поэтому просто перестаём отвечать. iPhone уйдёт, как только
         * его пакет не примут, а Android через 15–50 секунд тишины. Вернувшись, сосед подпишется заново.
         */
        override fun close(reason: String) {
            if (links[central.key] !== this) return
            links.remove(central.key)
            journal.info(Part.Bluetooth, "link_down", "Соединение закрыто: $reason", "link" to id, "side" to "in")
            onClosed(this)
            emit(RadioEvent.LinkDown(id))
        }
    }
}
