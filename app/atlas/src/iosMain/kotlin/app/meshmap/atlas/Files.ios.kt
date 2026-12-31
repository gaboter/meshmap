package app.meshmap.atlas

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import okio.Path
import okio.Source
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey
import platform.Foundation.create
import platform.posix.memcpy
import platform.zlib.crc32

/** Вместе с тем, что система ради нас освободит. Если она не ответила, считаем, что место есть: запись всё равно скажет правду. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun freeSpace(folder: Path): Long {
    val key = NSURLVolumeAvailableCapacityForImportantUsageKey
    return when (val bytes = NSURL.fileURLWithPath(folder.toString()).resourceValuesForKeys(listOf(key), null)?.get(key)) {
        is NSNumber -> bytes.longLongValue
        is Number -> bytes.toLong()
        else -> Long.MAX_VALUE
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun writeZip(target: Path, entries: Map<String, () -> Source>): Unit =
    writeStoredZip(target, entries) { before, bytes, count ->
        bytes.usePinned { crc32(before.convert(), it.addressOf(0).reinterpret(), count.convert()) }.toLong()
    }

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { copy ->
    if (copy.isNotEmpty()) copy.usePinned { memcpy(it.addressOf(0), bytes, length) }
}
