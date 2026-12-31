package app.meshmap.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Затемнение рисуем сами, того же цвета, что и на остальных платформах. Отступы от выреза и клавиатуры тоже ставим сами. */
@OptIn(ExperimentalComposeUiApi::class)
private val WHOLE_SCREEN = DialogProperties(
    usePlatformDefaultWidth = false,
    usePlatformInsets = false,
    useSoftwareKeyboardInset = false,
    scrimColor = Color.Transparent,
)

@Composable
internal actual fun PlatformDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    Dialog(onDismiss, WHOLE_SCREEN) {
        // Окно создаётся заново и не знает о выбранном размере интерфейса.
        CompositionLocalProvider(LocalDensity provides density, content = content)
    }
}
