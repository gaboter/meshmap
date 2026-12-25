package app.meshmap.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

@Composable
internal actual fun PlatformDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) {
            // Затемнение рисуем сами, того же цвета, что и на остальных платформах.
            window?.setDimAmount(0f)
            // У диалога своё окно, и строки телефона в нём надо прятать отдельно.
            window?.hideBars()
        }
        // Окно создаётся заново и не знает о выбранном размере интерфейса.
        CompositionLocalProvider(LocalDensity provides density, content = content)
    }
}
