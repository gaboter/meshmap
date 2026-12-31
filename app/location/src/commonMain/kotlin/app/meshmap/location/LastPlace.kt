package app.meshmap.location

import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM

/**
 * Последнее место, которое нашли спутники. Переживает закрытие приложения и перезагрузку.
 *
 * У системы такое место тоже есть, но при выключенном GPS она его не отдаёт.
 */
internal class LastPlace(private val file: Path) {
    private val disk = FileSystem.SYSTEM

    fun read(): GpsFix? =
        try {
            file.takeIf(disk::exists)?.let { disk.read(it) { readUtf8() } }?.let(::parse)
        } catch (_: IOException) {
            null
        }

    /** Не записалось, например нет места: останется прежнее. */
    fun save(fix: GpsFix) {
        val fresh = "$file.new".toPath()
        try {
            file.parent?.let(disk::createDirectories)
            disk.write(fresh) { writeUtf8(listOf(fix.lat, fix.lon, fix.accuracy, fix.gpsTimeMs).joinToString(" ")) }
            disk.atomicMove(fresh, file)
        } catch (_: IOException) {
            discard(fresh)
        }
    }

    private fun discard(path: Path) {
        try {
            disk.delete(path)
        } catch (_: IOException) {
            // Диск недоступен: следующая запись начнёт этот файл заново.
        }
    }

    private fun parse(text: String): GpsFix? {
        val parts = text.split(" ")
        if (parts.size != 4) return null
        return GpsFix(
            lat = parts[0].toDoubleOrNull() ?: return null,
            lon = parts[1].toDoubleOrNull() ?: return null,
            accuracy = parts[2].toDoubleOrNull() ?: return null,
            speed = 0.0,
            course = null,
            gpsTimeMs = parts[3].toLongOrNull() ?: return null,
        )
    }
}
