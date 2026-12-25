package app.meshmap.design

import android.view.Window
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
