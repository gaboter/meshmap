package app.meshmap.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.TileLibrary
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.CoreCalls
import app.meshmap.feature.game.LocalDeviceControls
import app.meshmap.journal.FileJournal
import app.meshmap.journal.recordCrashes
import app.meshmap.journal.recordScreen
import app.meshmap.journal.recordStart
import app.meshmap.map.MapBoards
import app.meshmap.map.mapBoards
import app.meshmap.preferences.UserPreferences
import app.meshmap.server.SealCalls
import app.meshmap.server.sealCalls
import app.meshmap.server.watchNetwork
import app.meshmap.session.GameSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.context.startKoin
import platform.UIKit.UIViewController

/**
 * Всё приложение для iPhone. Создать один раз, в главном потоке и до конца запуска.
 *
 * В скобках то, чего Kotlin сам не может: ядро на Rust, шифр и карта. Их приносит Swift.
 */
public class IosApp(core: CoreCalls, seal: SealCalls, boards: MapBoards) {
    private var asked by mutableStateOf<OpenRequest?>(null)

    init {
        // Раньше всего остального: сервер начинает работать, как только соберутся части.
        sealCalls = seal
        mapBoards = boards
    }

    private val koin = startKoin { modules(iosModule(core)) }.koin

    init {
        koin.get<FileJournal>().apply {
            recordCrashes()
            recordStart(koin.get())
            recordScreen()
        }
        koin.get<CoroutineScope>().launch { shareMyColor(koin.get(), koin.get()) }
        watchNetwork(koin.get())
        boards.setUpNetwork(koin.get<TileLibrary>().requests)
    }

    /** Экран приложения. Должен быть корневым у окна. */
    public fun screen(): UIViewController {
        val session = koin.get<GameSession>()
        val preferences = koin.get<UserPreferences>()
        val incoming = koin.get<IncomingMaps>()
        val controls = IosControls { session.refreshDevices() }
        val content = ComposeUIViewController {
            // Пока настройки читаются, экран пуст: иначе светлая тема мигнула бы тёмной.
            val settings = preferences.settings.collectAsStateWithLifecycle(null).value ?: return@ComposeUIViewController
            MeshmapTheme(settings) {
                CompositionLocalProvider(LocalDeviceControls provides controls) {
                    MeshmapApp(session, asked, onAnswered = { asked = null })
                }
                UpdateFlow(koinViewModel(), SafariInstaller)
                AskAboutMap(incoming)
            }
        }
        return ScreenController(content).also { controls.screen = it }
    }

    /** Приложение открыли по ссылке отряда. */
    public fun open(link: String) {
        asked = OpenRequest.Link(link)
    }
}
