package app.meshmap.atlas

import okio.BufferedSink
import okio.Path
import okio.Source
import okio.buffer
import okio.use

/**
 * Архив без сжатия: картинки внутри и так сжаты. Нужен там, где система писать zip не умеет.
 *
 * [crc] продолжает CRC-32 следующим куском, начиная с нуля. Сумма стоит в архиве раньше содержимого,
 * поэтому каждый файл читается дважды.
 */
internal fun writeStoredZip(
    target: Path,
    entries: Map<String, () -> Source>,
    crc: (before: Long, bytes: ByteArray, count: Int) -> Long,
): Unit = files.write(target) {
    var at = 0L
    val written = entries.map { (name, open) ->
        val item = open().measure(name.encodeToByteArray(), at, crc)
        writeIntLe(ITEM)
        writeFacts(item)
        write(item.name)
        writeAll(open())
        at += ITEM_BYTES + item.name.size + item.size
        item
    }
    val listAt = at
    written.forEach { item ->
        writeIntLe(LIST_ITEM)
        writeShortLe(VERSION)
        writeFacts(item)
        // Примечание, номер тома и свойства файла: ничего этого нет.
        repeat(3) { writeShortLe(0) }
        writeIntLe(0)
        writeIntLe(item.at.toInt())
        write(item.name)
        at += LIST_ITEM_BYTES + item.name.size
    }
    writeIntLe(END)
    writeIntLe(0)
    repeat(2) { writeShortLe(written.size) }
    writeIntLe((at - listAt).toInt())
    writeIntLe(listAt.toInt())
    writeShortLe(0)
}

private class ZipItem(val name: ByteArray, val at: Long, val size: Long, val crc: Long)

private fun Source.measure(name: ByteArray, at: Long, crc: (Long, ByteArray, Int) -> Long): ZipItem = buffer().use { source ->
    val chunk = ByteArray(64 * 1024)
    var size = 0L
    var sum = 0L
    while (true) {
        val count = source.read(chunk)
        if (count < 0) break
        size += count
        sum = crc(sum, chunk, count)
    }
    ZipItem(name, at, size, sum)
}

/** Одинаковая часть заголовка у самого файла и у строки оглавления. */
private fun BufferedSink.writeFacts(item: ZipItem) {
    writeShortLe(VERSION)
    writeShortLe(NAME_IN_UTF8)
    // Без сжатия, время 0:00.
    repeat(2) { writeShortLe(0) }
    writeShortLe(FIRST_DAY)
    writeIntLe(item.crc.toInt())
    repeat(2) { writeIntLe(item.size.toInt()) }
    writeShortLe(item.name.size)
    writeShortLe(0)
}

private const val ITEM = 0x04034b50
private const val ITEM_BYTES = 30
private const val LIST_ITEM = 0x02014b50
private const val LIST_ITEM_BYTES = 46
private const val END = 0x06054b50
private const val VERSION = 20
private const val NAME_IN_UTF8 = 0x0800

/** 1 января 1980 года, раньше zip не умеет. */
private const val FIRST_DAY = 0x21
