package app.meshmap.update

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Выпуски приложения на GitHub. О телефоне и игроке ничего не сообщает, только номер своей версии.
 *
 * [folder] целиком принадлежит этому классу. [accepts] решает, годится ли скачанный файл для установки.
 */
public class GitHubUpdates(
    client: OkHttpClient,
    override val installed: String,
    private val folder: File,
    private val journal: Journal,
    private val accepts: (File) -> Boolean,
) : Updates {
    /** На адрес без шифрования не переходим, даже если туда отправит сам сервер. */
    private val client = client.newBuilder().followSslRedirects(false).build()

    override suspend fun check(): Checked = try {
        ask(LATEST) { answer ->
            when {
                answer.code == NOT_FOUND -> Checked.Latest // Выпусков ещё не было.
                !answer.isSuccessful -> throw IOException("Ответ ${answer.code}")
                else -> readRelease(answer.body?.string().orEmpty(), installed)
            }
        }
    } catch (error: IOException) {
        failed("update_check_failed", "Обновление не проверилось", error)
        Checked.NoAnswer
    } catch (error: IllegalArgumentException) {
        failed("update_check_failed", "Ответ GitHub не разобрать", error)
        Checked.NoAnswer
    }

    override suspend fun download(release: Release, onProgress: (Float) -> Unit): Downloaded {
        val file = File(folder, fileName(release.version))
        val part = File(folder, "${file.name}.part")
        return try {
            if (!withContext(Dispatchers.IO) { file.isFile && file.matches(release) && accepts(file) }) {
                withContext(Dispatchers.IO) { clear() }
                ask(release.url) { it.save(part, release.bytes, onProgress) }
                if (!withContext(Dispatchers.IO) { keep(part, file, release) }) {
                    journal.warn(Part.App, "update_broken", "Скачанная версия не прошла проверку", "version" to release.version)
                    return Downloaded.Broken
                }
            }
            Downloaded.Ready(file.path)
        } catch (error: IOException) {
            failed("update_failed", "Новая версия не скачалась", error)
            Downloaded.Failed
        } finally {
            part.delete()
        }
    }

    override suspend fun ready(): String? = withContext(Dispatchers.IO) {
        folder.listFiles().orEmpty().find { it.extension == "apk" && accepts(it) }?.path
    }

    /** Удаляет недокачанное и то, что уже установлено. */
    public suspend fun cleanUp(): Unit = withContext(Dispatchers.IO) {
        folder.listFiles().orEmpty().filterNot { it.extension == "apk" && accepts(it) }.forEach(File::delete)
    }

    /** Проверенный [part] становится [file]. Android узнаёт приложение по файлу с обычным именем, поэтому [accepts] после. */
    private fun keep(part: File, file: File, release: Release): Boolean {
        if (!part.matches(release)) return false
        if (!part.renameTo(file)) throw IOException("Файл не переименовать")
        return accepts(file).also { if (!it) file.delete() }
    }

    private fun clear() {
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw IOException("Папку не создать")
    }

    /** Отмена сразу обрывает соединение, а не ждёт следующего куска. */
    private suspend fun <T> ask(url: String, read: suspend (Response) -> T): T = withContext(Dispatchers.IO) {
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", "meshmap/$installed").build())
        coroutineScope {
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use { read(it) }
            } catch (error: IOException) {
                ensureActive() // Оборвали сами: это отмена, а не ошибка сети.
                throw error
            } finally {
                watch.cancel()
            }
        }
    }

    private fun Response.save(into: File, bytes: Long, onProgress: (Float) -> Unit) {
        val body = body.takeIf { isSuccessful } ?: throw IOException("Ответ $code")
        val buffer = ByteArray(CHUNK)
        var saved = 0L
        into.outputStream().use { out ->
            body.byteStream().use { input ->
                while (saved <= bytes) { // Лишнего не качаем: такой файл всё равно не подойдёт.
                    val count = input.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    saved += count
                    onProgress((saved.toFloat() / bytes).coerceAtMost(1f))
                }
            }
        }
    }

    private fun failed(event: String, text: String, error: Exception) =
        journal.warn(Part.App, event, text, "reason" to error::class.simpleName)

    private companion object {
        const val LATEST = "https://api.github.com/repos/gaboter/meshmap/releases/latest"
        const val NOT_FOUND = 404
        const val CHUNK = 64 * 1024
    }
}

private fun File.matches(release: Release): Boolean = length() == release.bytes && (release.sha256 == null || sha256() == release.sha256)

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
