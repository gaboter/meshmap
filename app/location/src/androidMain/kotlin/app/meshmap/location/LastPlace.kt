package app.meshmap.location

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Последнее место, которое нашли спутники. Переживает закрытие приложения и перезагрузку.
 *
 * У системы такое место тоже есть, но при выключенном GPS она его не отдаёт.
 */
internal class LastPlace(private val file: File) {

    fun read(): GpsFix? =
        try {
            file.takeIf(File::exists)?.readText()?.let(::parse)
        } catch (_: IOException) {
            null
        }

    /** Не записалось, например нет места: останется прежнее. */
    fun save(fix: GpsFix) {
        val fresh = File("$file.new")
        try {
            fresh.writeText(listOf(fix.lat, fix.lon, fix.accuracy, fix.gpsTimeMs).joinToString(" "))
            Files.move(fresh.toPath(), file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } catch (_: IOException) {
            fresh.delete()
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
