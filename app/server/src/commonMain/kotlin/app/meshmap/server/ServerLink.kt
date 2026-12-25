package app.meshmap.server

import app.meshmap.engine.MapPlace
import app.meshmap.engine.ServerCard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Соединение с сервером отряда. Держит его само: находит адрес и переподключается. */
public interface ServerLink {
    /** `null`: подключаться не к чему. */
    public val status: StateFlow<ServerStatus?>
    public val events: Flow<ServerEvent>

    /** Карты, включённые на сервере. После обрыва связи остаются последние известные. */
    public val files: StateFlow<List<ServerFile>>

    /** Держать связь с этим сервером, `null`: ни с каким. */
    public fun follow(target: ServerTarget?)

    /** Ядро начало игру заново и о прежнем соединении не знает: соединиться ещё раз. */
    public fun restart()

    public fun send(link: Int, packet: ByteArray)
    public fun disconnect(link: Int)

    /** Появилась сеть: не ждать следующей попытки. */
    public fun hurry()

    /** Передаёт код отряда компьютеру, который ещё без отряда. */
    public suspend fun handOver(card: ServerCard, code: String): HandOver

    public companion object {
        /** Номера соединений с сервером начинаются отсюда, поэтому с Bluetooth не путаются. */
        public const val FIRST_LINK: Int = 1_000_000_000

        /** Больше любой записи ядра, резать их на части незачем. */
        public const val MTU: Int = 16_000
    }
}

public data class ServerTarget(
    val card: ServerCard,
    /** Ключ карт и журналов, см. [app.meshmap.engine.Server.filesKey]. */
    val filesKey: String,
    /** Мой номер игрока. */
    val player: Long,
)

public sealed interface ServerEvent {
    public data class LinkUp(val link: Int) : ServerEvent
    public data class LinkDown(val link: Int) : ServerEvent
    public class Packet(public val link: Int, public val bytes: ByteArray) : ServerEvent
}

public data class ServerFile(
    /** Отпечаток содержимого: SHA-256, 64 шестнадцатеричных знака. */
    val id: String,
    val name: String,
    val bytes: Long,
    /** `null`: карта лежит как в файле. */
    val place: MapPlace? = null,
    /** Видимость от 0 до 1. */
    val opacity: Float = 1f,
)

public enum class HandOver {
    Done,

    /** У компьютера уже другой отряд. */
    Busy,

    /** Ни один адрес не ответил. */
    NoAnswer,
}
