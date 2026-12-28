package app.meshmap.android

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay

private const val WAIT_MS = 5_000L

/** Случайное «назад» на первом экране не закрывает приложение: нужно второе, пока видно сообщение. [say] его показывает. */
@Composable
internal fun ExitOnSecondBack(say: (String) -> Unit = LocalNotices.current::say) {
    val text = stringResource(R.string.back_again_to_exit)
    var asked by remember { mutableStateOf(false) }
    BackHandler(enabled = !asked) {
        asked = true
        say(text)
    }
    LaunchedEffect(asked) {
        if (asked) {
            delay(WAIT_MS)
            asked = false
        }
    }
}
