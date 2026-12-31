package app.meshmap.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import app.meshmap.files.rememberFileSharer
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Собирает журнал в один файл с понятным именем и возвращает путь. `null`, если на телефоне нет места. */
public fun interface JournalExporter {
    public suspend fun export(): String?
}

/** Возвращает функцию, которая собирает журнал в один файл и открывает системное «Поделиться». */
@Composable
internal fun rememberJournalSharer(): () -> Unit {
    val exporter = koinInject<JournalExporter>()
    val share = rememberFileSharer()
    val notices = LocalNotices.current
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            exporter.export()?.let(share) ?: notices.say("Журнал не собрался: на телефоне нет места")
        }
    }
}
