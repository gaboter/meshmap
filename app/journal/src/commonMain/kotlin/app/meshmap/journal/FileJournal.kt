package app.meshmap.journal

import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.SYSTEM
import okio.buffer
import okio.use

/**
 * Журнал в папке [folder]. Лежит частями: в последнюю пишем, остальные ждут отправки на сервер.
 * Отправленные части остаются, чтобы журналом можно было поделиться целиком, пока хватает места.
 */
public class FileJournal(
    private val folder: Path,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : Journal {

    /** Часть журнала, которой на сервере ещё нет. */
    public class Piece internal constructor(internal val file: Path) {
        public fun read(): ByteArray = disk.read(file) { readByteArray() }
    }

    /** Все поля и файлы ниже трогает только этот поток. */
    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private val writer = CoroutineScope(SupervisorJob() + newSingleThreadContext("meshmap-journal"))
    private val json = Json { explicitNulls = false }
    private var current: Path? = null
    private var last: Line? = null
    private var repeats = 0

    override fun write(level: Level, part: Part, event: String, text: String, data: Map<String, String>) {
        val line = Line(now(), level, part, event, scrub(text), data.mapValues { scrub(it.value) }.ifEmpty { null })
        onWriter { append(line) }
    }

    /** Закрывает текущую часть и отдаёт всё неотправленное, старое впереди. */
    public fun unsent(): List<Piece> = fromWriter {
        current = null
        pieces().filterNot { it.isSent }.map(::Piece)
    }

    public fun markSent(piece: Piece) {
        onWriter { disk.atomicMove(piece.file, folder / (piece.file.name.removeSuffix(FRESH) + SENT)) }
    }

    /** Весь журнал одним файлом: чтобы отдать его без сервера. */
    public fun export(into: Path): Path = fromWriter {
        into.parent?.let(disk::createDirectories)
        disk.write(into) { pieces().forEach { piece -> disk.source(piece).use(::writeAll) } }
        into
    }

    /** Дождаться, пока всё написанное окажется на диске. Нужно, когда приложение сейчас упадёт. */
    public fun flush() {
        runCatching { runBlocking { withTimeoutOrNull(FLUSH) { onWriter {}.await() } } }
    }

    /** Одна и та же беда каждую секунду не должна вытеснить из журнала всё остальное. */
    private fun append(line: Line) {
        val previous = last
        if (previous != null && previous.isSameAs(line) && line.at - previous.at in 0 until REPEAT_MS) {
            repeats++
            return
        }
        if (repeats > 0 && previous != null) {
            store(previous.copy(at = line.at, data = previous.data.orEmpty() + ("repeats" to repeats.toString())))
        }
        repeats = 0
        last = line
        store(line)
    }

    private fun store(line: Line) {
        try {
            val file = current?.takeIf { it.length < PIECE_BYTES } ?: startPiece(line.at)
            disk.appendingSink(file).buffer().use { it.writeUtf8(json.encodeToString(Line.serializer(), line) + "\n") }
        } catch (_: IOException) {
            // Диск полон или недоступен. Журнал не повод ронять игру.
        }
    }

    private fun startPiece(at: Long): Path {
        disk.createDirectories(folder)
        val pieces = pieces()
        var total = pieces.sumOf { it.length }
        pieces.takeWhile { old -> (total > MAX_BYTES - PIECE_BYTES).also { full -> if (full) total -= old.length } }
            .forEach(::delete)
        // Часы могли перевести назад, а порядок частей держится на имени.
        val name = maxOf(at, (pieces().lastOrNull()?.startedAt ?: 0) + 1)
        return (folder / "$name$FRESH").also { current = it }
    }

    private fun pieces(): List<Path> =
        disk.listOrNull(folder).orEmpty().filter { it.name.endsWith(FRESH) }.sortedBy { it.startedAt }

    private fun delete(old: Path) {
        try {
            disk.delete(old)
        } catch (_: IOException) {
            // Не удалилась сейчас, удалится со следующей частью.
        }
    }

    private val Path.length: Long get() = disk.metadataOrNull(this)?.size ?: 0
    private val Path.startedAt: Long get() = name.substringBefore('.').toLongOrNull() ?: 0
    private val Path.isSent: Boolean get() = name.endsWith(SENT)

    private fun Line.isSameAs(other: Line) = part == other.part && event == other.event && text == other.text

    private fun <T> onWriter(work: () -> T): Deferred<T> = writer.async { work() }

    private fun <T> fromWriter(work: () -> T): T = runBlocking { onWriter(work).await() }

    private companion object {
        val disk = FileSystem.SYSTEM
        const val FRESH = ".jsonl"
        const val SENT = ".sent.jsonl"
        const val PIECE_BYTES = 128 * 1024L
        const val MAX_BYTES = 2 * 1024 * 1024L
        const val REPEAT_MS = 10_000L
        val FLUSH = 2.seconds
    }
}
