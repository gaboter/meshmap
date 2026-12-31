package app.meshmap.update

import app.meshmap.journal.Journal
import app.meshmap.net.Http

/** Приложение на iPhone само себя не ставит, поэтому вместо скачивания ведёт на страницу выпуска. */
public class PageUpdates(http: Http, override val installed: String, journal: Journal) : Updates {
    private val gitHub = GitHub(http, installed, journal)

    override suspend fun check(): Checked = gitHub.check("ipa")

    override suspend fun download(release: Release, onProgress: (Float) -> Unit): Downloaded = Downloaded.Ready(PAGE)

    override suspend fun ready(): String? = null

    private companion object {
        /** Открывает страницу последнего выпуска: о нём и сообщил [check]. */
        const val PAGE = "https://github.com/gaboter/meshmap/releases/latest"
    }
}
