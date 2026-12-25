package app.meshmap.journal

import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Журнал в папке [folder]. Лежит частями: в последнюю пишем, остальные ждут отправки на сервер.
 * Отправленные части остаются, чтобы журналом можно было поделиться целиком, пока хватает места.
 */
public class FileJournal(
    private val folder: File,
    private val now: () -> Long = System::currentTimeMillis,
) : Journal {

    /** Часть журнала, которой на сервере ещё нет. */
    public class Piece internal constructor(internal val file: File) {
        public fun read(): ByteArray = file.readBytes()
    }

    /** Все поля и файлы ниже трогает только этот поток. */
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "meshmap-journal").apply { isDaemon = true } }
    private val json = Json { explicitNulls = false }
    private var current: File? = null
    private var last: Line? = null
    private var repeats = 0

    override fun write(level: Level, part: Part, event: String, text: String, data: Map<String, String>) {
        val line = Line(now(), level, part, event, scrub(text), data.mapValues { scrub(it.value) }.ifEmpty { null })
        onWriter { append(line) }
    }

    /** Закрывает текущую часть и отдаёт всё неотправленное, старое впереди. */
    public fun unsent(): List<Piece> = onWriter {
        current = null
        pieces().filterNot { it.isSent }.map(::Piece)
    }.get()

    public fun markSent(piece: Piece) {
        onWriter { piece.file.renameTo(File(folder, piece.file.nameWithoutExtension + SENT)) }
    }

    /** Весь журнал одним файлом: чтобы отдать его без сервера. */
    public fun export(into: File): File = onWriter {
        into.apply {
            parentFile?.mkdirs()
            outputStream().use { out -> pieces().forEach { piece -> piece.inputStream().use { it.copyTo(out) } } }
        }
    }.get()

    /** Дождаться, пока всё написанное окажется на диске. Нужно, когда приложение сейчас упадёт. */
    public fun flush() {
        runCatching { onWriter {}.get(FLUSH_SECONDS, TimeUnit.SECONDS) }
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
            val file = current?.takeIf { it.length() < PIECE_BYTES } ?: startPiece(line.at)
            file.appendText(json.encodeToString(Line.serializer(), line) + "\n")
        } catch (_: IOException) {
            // Диск полон или недоступен. Журнал не повод ронять игру.
        }
    }

    private fun startPiece(at: Long): File {
        folder.mkdirs()
        val pieces = pieces()
        var total = pieces.sumOf(File::length)
        pieces.takeWhile { old -> (total > MAX_BYTES - PIECE_BYTES).also { full -> if (full) total -= old.length() } }
            .forEach(File::delete)
        // Часы могли перевести назад, а порядок частей держится на имени.
        val name = maxOf(at, (pieces().lastOrNull()?.startedAt ?: 0) + 1)
        return File(folder, "$name$FRESH").also { current = it }
    }

    private fun pieces(): List<File> =
        folder.listFiles { file -> file.name.endsWith(FRESH) }.orEmpty().sortedBy { it.startedAt }

    private val File.startedAt: Long get() = name.substringBefore('.').toLongOrNull() ?: 0
    private val File.isSent: Boolean get() = name.endsWith(SENT)

    private fun Line.isSameAs(other: Line) = part == other.part && event == other.event && text == other.text

    private fun <T> onWriter(work: () -> T): Future<T> = writer.submit(work)

    private companion object {
        const val FRESH = ".jsonl"
        const val SENT = ".sent.jsonl"
        const val PIECE_BYTES = 128 * 1024L
        const val MAX_BYTES = 2 * 1024 * 1024L
        const val REPEAT_MS = 10_000L
        const val FLUSH_SECONDS = 2L
    }
}
