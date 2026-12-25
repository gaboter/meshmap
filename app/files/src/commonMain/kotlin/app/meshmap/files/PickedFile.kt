package app.meshmap.files

import androidx.compose.runtime.Composable

/** Файл, который игрок выбрал сам. Читать не в главном потоке. */
public interface PickedFile {
    public val name: String

    /** `null`, если источник размер не сообщает. */
    public val size: Long?

    /** Отдаёт содержимое кусками. Прерывается, если [onChunk] вернул `false`. */
    public fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean)
}

public fun PickedFile.readAll(limit: Int): ByteArray? {
    val chunks = mutableListOf<ByteArray>()
    var total = 0
    read { bytes, count ->
        total += count
        chunks += bytes.copyOf(count)
        total <= limit
    }
    if (total > limit) return null
    val result = ByteArray(total)
    chunks.fold(0) { at, chunk -> chunk.copyInto(result, at); at + chunk.size }
    return result
}

public enum class FileKind {
    Any,
    Picture,

    /** Снимок из галереи телефона, а не из папок. */
    Photo,
}

/** Возвращает функцию, которая открывает системный выбор файла. */
@Composable
public expect fun rememberFilePicker(kind: FileKind, onPicked: (PickedFile) -> Unit): () -> Unit

/** Возвращает функцию, которая открывает системное окно «Поделиться» для файла по его пути. */
@Composable
public expect fun rememberFileSharer(): (path: String) -> Unit

/** То же для текста: ссылки или кода. */
@Composable
public expect fun rememberTextSharer(): (text: String) -> Unit
