package app.meshmap.net

import okio.BufferedSource

/** Интернет и сеть отряда. У каждой системы своя библиотека внутри. */
public interface Http {
    /**
     * Ждёт ответа и отдаёт его [read], пока соединение открыто. Код ответа не проверяет.
     *
     * Бросает [okio.IOException], если ответа нет или он оборвался. Отмена обрывает запрос.
     * [read] может читать долго и не в главном потоке.
     */
    public suspend fun <T> send(request: HttpRequest, read: (HttpAnswer) -> T): T

    /** Открывает WebSocket. Всё, что с ним происходит, узнаёт [listener], по порядку. */
    public fun openSocket(url: String, listener: SocketListener): Socket
}

/** [body] есть: это POST, иначе GET. [timeoutMs]: на весь запрос вместе с чтением, `null`: только на тишину в нём. */
public class HttpRequest(
    public val url: String,
    public val headers: Map<String, String> = emptyMap(),
    public val body: ByteArray? = null,
    public val timeoutMs: Long? = null,
)

public abstract class HttpAnswer(public val code: Int, public val body: BufferedSource) {
    /** Регистр букв в [name] не важен. */
    public abstract fun header(name: String): String?

    public val isGood: Boolean get() = code in 200..299
}

public interface Socket {
    /** `false`: соединения уже нет. */
    public fun send(text: String): Boolean
    public fun send(bytes: ByteArray): Boolean

    /** Прощается и закрывает: то, что уже в очереди, успевает уйти. */
    public fun close(): Boolean

    /** Рвёт сразу. */
    public fun cancel()
}

/** Вызывается в чужом потоке. */
public interface SocketListener {
    public fun onOpen()
    public fun onText(text: String)
    public fun onBytes(bytes: ByteArray)

    /** Больше ничего не придёт. [reason] попадает только в журнал. */
    public fun onClosed(reason: String)
}
