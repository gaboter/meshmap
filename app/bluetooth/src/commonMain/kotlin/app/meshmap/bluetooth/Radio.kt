package app.meshmap.bluetooth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Связь с соседями. Решения принимает ядро, здесь только их исполнение. */
public interface Radio {
    public val state: StateFlow<RadioState>
    public val events: Flow<RadioEvent>

    /** Показывать себя под номером [me] и искать телефоны с тем же [service]. */
    public fun start(service: String, me: Long)
    public fun stop()

    public fun connect(peer: Long)
    public fun disconnect(link: Int)
    public fun send(link: Int, packet: ByteArray)

    /** Перечитать состояние, например когда игрок дал разрешение. */
    public fun refresh()
}

public enum class RadioState { Ready, Off, Denied, Unsupported }

public sealed interface RadioEvent {
    /** [rssi]: сила рекламы, дБм. `null`: телефон её не измерил. */
    public data class PeerSeen(val peer: Long, val rssi: Int?) : RadioEvent
    public data class ConnectFailed(val peer: Long) : RadioEvent
    public data class LinkUp(val link: Int, val outgoing: Boolean, val mtu: Int) : RadioEvent
    public data class LinkDown(val link: Int) : RadioEvent
    public data class LinkRssi(val link: Int, val rssi: Int) : RadioEvent
    public class Packet(val link: Int, val bytes: ByteArray) : RadioEvent
}
