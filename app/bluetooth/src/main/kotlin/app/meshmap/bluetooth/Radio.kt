package app.meshmap.bluetooth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Связь с соседями. Решения принимает ядро, здесь только их исполнение. */
interface Radio {
    val state: StateFlow<RadioState>
    val events: Flow<RadioEvent>

    /** Показывать себя под номером [me] и искать телефоны с тем же [service]. */
    fun start(service: UUID, me: Long)
    fun stop()

    fun connect(peer: Long)
    fun disconnect(link: Int)
    fun send(link: Int, packet: ByteArray)

    /** Перечитать состояние, например когда игрок дал разрешение. */
    fun refresh()
}

enum class RadioState { Ready, Off, Denied, Unsupported }

sealed interface RadioEvent {
    /** [rssi]: сила рекламы, дБм. `null`: телефон её не измерил. */
    data class PeerSeen(val peer: Long, val rssi: Int?) : RadioEvent
    data class ConnectFailed(val peer: Long) : RadioEvent
    data class LinkUp(val link: Int, val outgoing: Boolean, val mtu: Int) : RadioEvent
    data class LinkDown(val link: Int) : RadioEvent
    data class LinkRssi(val link: Int, val rssi: Int) : RadioEvent
    class Packet(val link: Int, val bytes: ByteArray) : RadioEvent
}
