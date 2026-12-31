package app.meshmap.engine

/** Ответ ядра. [handle] заполнен только у [CoreCalls.open]. */
public class CoreReply(public val text: String, public val failed: Boolean, public val handle: Long)

/** Те же функции ядра, но вызывает их Swift: ошибку он возвращает, а не бросает. */
public interface CoreCalls {
    public fun open(path: String): CoreReply
    public fun restore(handle: Long, unixMs: Long, steadyMs: Long): CoreReply
    public fun dispatch(handle: Long, unixMs: Long, steadyMs: Long, event: String): CoreReply
    public fun snapshot(handle: Long, unixMs: Long, steadyMs: Long): CoreReply
    public fun answer(handle: Long, unixMs: Long, steadyMs: Long, query: String): CoreReply
    public fun close(handle: Long)
}

public class SwiftCore(private val calls: CoreCalls) : CoreDoor {
    override fun open(path: String): Long = calls.open(path).checked().handle

    override fun restore(handle: Long, unixMs: Long, steadyMs: Long): String =
        calls.restore(handle, unixMs, steadyMs).checked().text

    override fun dispatch(handle: Long, unixMs: Long, steadyMs: Long, event: String): String =
        calls.dispatch(handle, unixMs, steadyMs, event).checked().text

    override fun snapshot(handle: Long, unixMs: Long, steadyMs: Long): String =
        calls.snapshot(handle, unixMs, steadyMs).checked().text

    override fun answer(handle: Long, unixMs: Long, steadyMs: Long, query: String): String =
        calls.answer(handle, unixMs, steadyMs, query).checked().text

    override fun close(handle: Long): Unit = calls.close(handle)

    private fun CoreReply.checked() = also { check(!failed) { text } }
}
