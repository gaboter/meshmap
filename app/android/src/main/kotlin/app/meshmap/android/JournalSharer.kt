package app.meshmap.android

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import app.meshmap.files.rememberFileSharer
import app.meshmap.journal.FileJournal
import java.io.File
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Возвращает функцию, которая собирает журнал в один файл и открывает системное «Поделиться». */
@Composable
internal fun rememberJournalSharer(): () -> Unit {
    val context = LocalContext.current
    val journal = koinInject<FileJournal>()
    val share = rememberFileSharer()
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            val file = withContext(Dispatchers.IO) { journal.exportOrNull(context) }
            if (file != null) share(file.path) else Toast.makeText(context, R.string.journal_not_saved, Toast.LENGTH_LONG).show()
        }
    }
}

/** `null`, если на телефоне нет места. Папка указана в `shared_files.xml`. */
private fun FileJournal.exportOrNull(context: Context): File? = try {
    export(File(context.filesDir, "journal/shared/meshmap-журнал.txt"))
} catch (_: ExecutionException) {
    null
}
