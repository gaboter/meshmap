package app.meshmap.update

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import app.meshmap.net.Http
import app.meshmap.net.HttpAnswer
import app.meshmap.net.HttpRequest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.IOException

/** Спрашивает GitHub о выпусках. О телефоне и игроке ничего не сообщает, только номер своей версии. */
internal class GitHub(private val http: Http, private val installed: String, private val journal: Journal) {

    /** [kind]: расширение файла, который подходит этому телефону. */
    suspend fun check(kind: String): Checked = try {
        ask(LATEST) { answer ->
            when {
                answer.code == NOT_FOUND -> Checked.Latest // Выпусков ещё не было.
                !answer.isGood -> throw IOException("Ответ ${answer.code}")
                else -> readRelease(answer.body.readUtf8(), installed, kind)
            }
        }
    } catch (error: IOException) {
        failed("update_check_failed", "Обновление не проверилось", error)
        Checked.NoAnswer
    } catch (error: IllegalArgumentException) {
        failed("update_check_failed", "Ответ GitHub не разобрать", error)
        Checked.NoAnswer
    }

    suspend fun <T> ask(url: String, read: (HttpAnswer) -> T): T = try {
        http.send(HttpRequest(url, mapOf("User-Agent" to "meshmap/$installed")), read)
    } catch (error: IOException) {
        currentCoroutineContext().ensureActive() // Оборвали сами: это отмена, а не ошибка сети.
        throw error
    }

    fun failed(event: String, text: String, error: Exception): Unit =
        journal.warn(Part.App, event, text, "reason" to error::class.simpleName)

    private companion object {
        const val LATEST = "https://api.github.com/repos/gaboter/meshmap/releases/latest"
        const val NOT_FOUND = 404
    }
}
