package app.meshmap.android

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMaps
import app.meshmap.design.FullScreen
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.hideBars
import app.meshmap.feature.game.LocalDeviceControls
import app.meshmap.feature.settings.UpdateViewModel
import app.meshmap.preferences.UserPreferences
import app.meshmap.session.GameSession
import app.meshmap.shell.AskAboutMap
import app.meshmap.shell.MeshmapApp
import app.meshmap.shell.OpenRequest
import app.meshmap.shell.UpdateFlow
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {

    private val session: GameSession by inject()
    private val preferences: UserPreferences by inject()
    private val controls = SystemControls(this) { session.refreshDevices() }
    private val updates: UpdateViewModel by viewModel()
    private val installer = ApkInstaller(this) { allowed -> updates.continueInstall(allowed) }
    private val incoming: IncomingMaps by inject()
    private val mapNotification: MapNotification by inject()
    private var asked by mutableStateOf<OpenRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) asked = intent.openRequest()
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        wakeFramesOnStart()
        setContent {
            // Пока настройки читаются, экран пуст: иначе светлая тема мигнула бы тёмной.
            val settings = preferences.settings.collectAsStateWithLifecycle(null).value ?: return@setContent
            MeshmapTheme(settings) {
                val back = MeshmapTheme.colors.window.toArgb()
                LaunchedEffect(back) { window.setBackgroundDrawable(back.toDrawable()) }
                CompositionLocalProvider(LocalDeviceControls provides controls) {
                    FullScreen { MeshmapApp(session, asked, onAnswered = { asked = null }) }
                }
                UpdateFlow(updates, installer)
                AskAboutMap(incoming)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.openRequest()?.let { asked = it }
    }

    /** Строки телефона показываются, только если потянуть от края. Диалоги и другие приложения возвращают их, поэтому прячем каждый раз. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.hideBars()
    }

    override fun onStart() {
        super.onStart()
        mapNotification.setOnScreen(true)
    }

    override fun onStop() {
        mapNotification.setOnScreen(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Пока приложение было в стороне, игрок мог что-то включить или разрешить.
        session.refreshDevices()
    }
}
