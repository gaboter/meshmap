package app.meshmap.shell

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

private const val WAIT_MS = 5_000L

@Composable
internal actual fun ExitOnSecondBack(say: (String) -> Unit) {
    var asked by remember { mutableStateOf(false) }
    BackHandler(enabled = !asked) {
        asked = true
        say("Ещё раз «назад», чтобы свернуть")
    }
    LaunchedEffect(asked) {
        if (asked) {
            delay(WAIT_MS)
            asked = false
        }
    }
}
