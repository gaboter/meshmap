package app.meshmap.android

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** Столько же висит короткое сообщение. */
private const val WAIT_MS = 2_000L

/** Случайное «назад» на первом экране не закрывает приложение: нужно второе, пока видно сообщение. */
@Composable
internal fun ExitOnSecondBack() {
    val context = LocalContext.current
    var asked by remember { mutableStateOf(false) }
    BackHandler(enabled = !asked) {
        asked = true
        Toast.makeText(context, R.string.back_again_to_exit, Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(asked) {
        if (asked) {
            delay(WAIT_MS)
            asked = false
        }
    }
}
