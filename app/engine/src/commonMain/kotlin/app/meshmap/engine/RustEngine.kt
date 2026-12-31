package app.meshmap.engine

import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/** Функции ядра на Rust из `core/ffi`. Данные идут строками JSON. При ошибке ядра бросают [IllegalStateException]. */
public interface CoreDoor {
    public fun open(path: String): Long
    public fun restore(handle: Long, unixMs: Long, steadyMs: Long): String
    public fun dispatch(handle: Long, unixMs: Long, steadyMs: Long, event: String): String
    public fun snapshot(handle: Long, unixMs: Long, steadyMs: Long): String
    public fun answer(handle: Long, unixMs: Long, steadyMs: Long, query: String): String
    public fun close(handle: Long)
}

/**
 * Ядро на Rust. База данных лежит в [database].
 *
 * [steadyTime]: миллисекунды по часам, которые нельзя перевести и которые не стоят, когда телефон спит.
 */
public class RustEngine(database: String, private val core: CoreDoor, private val steadyTime: () -> Long) : MeshEngine {

    /** Ядро ждёт все поля, поэтому пишем и те, что равны значению по умолчанию. */
    private val json = Json { explicitNulls = false; encodeDefaults = true }
    private val handle = core.open(database)

    override fun restore(): Outcome =
        json.decodeFromString(core.restore(handle, unixTime(), steadyTime()))

    override fun dispatch(event: Event): Outcome =
        json.decodeFromString(
            core.dispatch(handle, unixTime(), steadyTime(), json.encodeToString(Event.serializer(), event)),
        )

    override fun snapshot(): Snapshot =
        json.decodeFromString(core.snapshot(handle, unixTime(), steadyTime()))

    override fun track(id: Long): Track = json.decodeFromString(ask(Query.Track(id)))

    override fun picture(id: String): ByteArray? =
        json.decodeFromString<String?>(ask(Query.Picture(id)))?.let(Base64::decode)

    override fun links(): Links = json.decodeFromString(ask(Query.Links))

    override fun readCode(code: String): CodeContent? = json.decodeFromString(ask(Query.ReadCode(code)))

    override fun close(): Unit = core.close(handle)

    private fun ask(query: Query): String =
        core.answer(handle, unixTime(), steadyTime(), json.encodeToString(Query.serializer(), query))

    private fun unixTime() = Clock.System.now().toEpochMilliseconds()
}
