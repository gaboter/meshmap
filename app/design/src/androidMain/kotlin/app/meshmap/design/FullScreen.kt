package app.meshmap.design

import android.view.Window
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Прячет строку состояния и навигацию. Если потянуть от края, они ненадолго вернутся поверх экрана. */
public fun Window.hideBars() {
    WindowCompat.getInsetsController(this, decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }
}

/**
 * Экран, который не отводит место под строки телефона. Старый Android возвращает их отступы,
 * когда открывается окно, и без этого всё под окном сдвигалось бы. Вырез и клавиатура учитываются.
 */
@Composable
public fun FullScreen(content: @Composable () -> Unit) {
    val bars = WindowInsets.systemBars.exclude(WindowInsets.displayCutout).exclude(WindowInsets.ime)
    Box(Modifier.consumeWindowInsets(bars)) { content() }
}
