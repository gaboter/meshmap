package app.meshmap.engine

import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64

/**
 * Ядро на Rust. База данных лежит в [database].
 *
 * [steadyTime]: миллисекунды по часам, которые нельзя перевести и которые не стоят, когда телефон спит.
 */
public class RustEngine(database: File, private val steadyTime: () -> Long) : MeshEngine {

    /** Ядро ждёт все поля, поэтому пишем и те, что равны значению по умолчанию. */
    private val json = Json { explicitNulls = false; encodeDefaults = true }
    private val handle = NativeCore.open(database.path)

    override fun restore(): Outcome =
        json.decodeFromString(NativeCore.restore(handle, unixTime(), steadyTime()))

    override fun dispatch(event: Event): Outcome =
        json.decodeFromString(
            NativeCore.dispatch(handle, unixTime(), steadyTime(), json.encodeToString(Event.serializer(), event)),
        )

    override fun snapshot(): Snapshot =
        json.decodeFromString(NativeCore.snapshot(handle, unixTime(), steadyTime()))

    override fun track(id: Long): Track = json.decodeFromString(ask(Query.Track(id)))

    override fun picture(id: String): ByteArray? =
        json.decodeFromString<String?>(ask(Query.Picture(id)))?.let(Base64.getDecoder()::decode)

    override fun links(): Links = json.decodeFromString(ask(Query.Links))

    override fun readCode(code: String): CodeContent? = json.decodeFromString(ask(Query.ReadCode(code)))

    override fun close(): Unit = NativeCore.close(handle)

    private fun ask(query: Query): String =
        NativeCore.answer(handle, unixTime(), steadyTime(), json.encodeToString(Query.serializer(), query))

    private fun unixTime() = System.currentTimeMillis()
}

/** Функции из `core/ffi`. При ошибке ядра бросают [IllegalStateException]. */
internal object NativeCore {
    init {
        System.loadLibrary("meshmap")
    }

    external fun open(path: String): Long
    external fun restore(handle: Long, unixMs: Long, steadyMs: Long): String
    external fun dispatch(handle: Long, unixMs: Long, steadyMs: Long, event: String): String
    external fun snapshot(handle: Long, unixMs: Long, steadyMs: Long): String
    external fun answer(handle: Long, unixMs: Long, steadyMs: Long, query: String): String
    external fun close(handle: Long)
}
