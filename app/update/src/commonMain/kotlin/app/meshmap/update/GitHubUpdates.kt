package app.meshmap.update

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import app.meshmap.net.Http
import app.meshmap.net.HttpAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.HashingSink
import okio.IOException
import okio.Path
import okio.SYSTEM
import okio.blackholeSink
import okio.buffer
import okio.use

/**
 * Скачивает выпуски приложения с GitHub.
 *
 * [http] не должна переходить с адреса с шифрованием на адрес без него.
 * [folder] целиком принадлежит этому классу. [accepts] решает, годится ли скачанный файл для установки.
 */
public class GitHubUpdates(
    http: Http,
    override val installed: String,
    private val folder: Path,
    private val journal: Journal,
    private val accepts: (Path) -> Boolean,
) : Updates {
    private val gitHub = GitHub(http, installed, journal)

    override suspend fun check(): Checked = gitHub.check(KIND)

    override suspend fun download(release: Release, onProgress: (Float) -> Unit): Downloaded {
        val file = folder / fileName(release.version, KIND)
        val part = folder / "${file.name}.part"
        return try {
            if (!withContext(Dispatchers.IO) { file.matches(release) && accepts(file) }) {
                withContext(Dispatchers.IO) { clear() }
                gitHub.ask(release.url) { it.save(part, release.bytes, onProgress) }
                if (!withContext(Dispatchers.IO) { keep(part, file, release) }) {
                    journal.warn(Part.App, "update_broken", "Скачанная версия не прошла проверку", "version" to release.version)
                    return Downloaded.Broken
                }
            }
            Downloaded.Ready(file.toString())
        } catch (error: IOException) {
            gitHub.failed("update_failed", "Новая версия не скачалась", error)
            Downloaded.Failed
        } finally {
            remove(part)
        }
    }

    override suspend fun ready(): String? = withContext(Dispatchers.IO) {
        files().find { it.isReady() }?.toString()
    }

    /** Удаляет недокачанное и то, что уже установлено. */
    public suspend fun cleanUp(): Unit = withContext(Dispatchers.IO) {
        files().filterNot { it.isReady() }.forEach(::remove)
    }

    private fun files() = disk.listOrNull(folder).orEmpty()

    private fun Path.isReady() = name.endsWith(".$KIND") && accepts(this)

    /** Проверенный [part] становится [file]. Android узнаёт приложение по файлу с обычным именем, поэтому [accepts] после. */
    private fun keep(part: Path, file: Path, release: Release): Boolean {
        if (!part.matches(release)) return false
        disk.atomicMove(part, file)
        return accepts(file).also { if (!it) remove(file) }
    }

    private fun clear() {
        disk.deleteRecursively(folder)
        disk.createDirectories(folder)
    }

    private fun remove(file: Path) {
        try {
            disk.delete(file)
        } catch (_: IOException) {
            // Уберём в следующий раз.
        }
    }

    private fun HttpAnswer.save(into: Path, bytes: Long, onProgress: (Float) -> Unit) {
        if (!isGood) throw IOException("Ответ $code")
        val buffer = ByteArray(CHUNK)
        var saved = 0L
        disk.write(into) {
            while (saved <= bytes) { // Лишнего не качаем: такой файл всё равно не подойдёт.
                val count = body.read(buffer)
                if (count < 0) break
                write(buffer, 0, count)
                saved += count
                onProgress((saved.toFloat() / bytes).coerceAtMost(1f))
            }
        }
    }

    private fun Path.matches(release: Release): Boolean {
        val found = disk.metadataOrNull(this) ?: return false
        return found.isRegularFile && found.size == release.bytes && (release.sha256 == null || sha256() == release.sha256)
    }

    private fun Path.sha256(): String {
        val digest = HashingSink.sha256(blackholeSink())
        digest.buffer().use { out -> disk.source(this).use(out::writeAll) }
        return digest.hash.hex()
    }

    private companion object {
        val disk = FileSystem.SYSTEM
        const val KIND = "apk"
        const val CHUNK = 64 * 1024
    }
}
