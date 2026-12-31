package app.meshmap.shell

import androidx.compose.ui.window.ComposeUIViewController
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.CoreCalls
import app.meshmap.engine.RustEngine
import app.meshmap.engine.SwiftCore
import app.meshmap.preferences.UserSettings
import platform.UIKit.UIViewController

/** Временный экран: проверяет, что ядро, шрифты и Compose вместе работают на iPhone. */
public fun probeViewController(core: CoreCalls, database: String): UIViewController {
    val engine = RustEngine(database, SwiftCore(core)) { 0 }
    engine.restore()
    val text = "Ядро отвечает: ${engine.snapshot().buttons.joinToString { it.title }}"
    return ComposeUIViewController { MeshmapTheme(UserSettings()) { Label(text) } }
}
