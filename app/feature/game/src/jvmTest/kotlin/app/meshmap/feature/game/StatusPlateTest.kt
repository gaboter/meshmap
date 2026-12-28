package app.meshmap.feature.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Game
import app.meshmap.engine.Player
import app.meshmap.engine.Vitals
import app.meshmap.preferences.UserSettings
import app.meshmap.session.GpsStatus
import app.meshmap.session.RadioStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** Экран 393×873, одна точка макета равна одному пикселю. */
class StatusPlateTest {
    private val me = Player(id = 1, callsign = "Ворон", vitals = Vitals.Alive, lastHeard = 0)
    private val game = Game(id = 7, name = "", solo = false, code = "", me = 1, players = listOf(me), markers = emptyList())
    private var state by mutableStateOf(GameState(game, emptyList(), RadioStatus.Off, GpsStatus.Off))
    private var open by mutableStateOf(false)
    private val asked = mutableListOf<String>()

    private val controls = object : DeviceControls {
        override var worksInBackground by mutableStateOf(true)
        override fun enableBluetooth() { asked += "Bluetooth" }
        override fun enableGps() { asked += "GPS" }
        override fun allowBackground() { asked += "Фон" }
        override fun holdScreen(landscape: Boolean?) = Unit
        override fun prepare(withBluetooth: Boolean) = Unit
    }

    @Test
    fun `Сама не раскрывается и кнопок не показывает`() = screen {
        tap(FIRST)
        tap(SECOND)
        assertFalse(open)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `Кнопки включения появляются после нажатия на плашку`() = screen {
        tap(PLATE)
        assertTrue(open)
        tap(FIRST)
        tap(SECOND)
        assertEquals(listOf("Bluetooth", "GPS"), asked)
    }

    @Test
    fun `Включённое пропадает, а плашка остаётся раскрытой`() = screen {
        tap(PLATE)
        state = state.copy(radio = RadioStatus.Ready)
        frames()
        tap(FIRST)
        assertEquals(listOf("GPS"), asked)
        assertTrue(open)
    }

    @Test
    fun `Работу в фоне просит, только когда GPS включён, и перестаёт, когда разрешили`() = screen {
        controls.worksInBackground = false
        state = state.copy(radio = RadioStatus.Ready)
        tap(PLATE)
        tap(FIRST)
        state = state.copy(gps = GpsStatus.Searching(0))
        frames()
        tap(FIRST)
        controls.worksInBackground = true
        frames()
        tap(FIRST)
        assertEquals(listOf("GPS", "Фон"), asked)
    }

    private fun screen(check: suspend ImageComposeScene.() -> Unit) = runBlocking {
        val scene = ImageComposeScene(393, 873, Density(1f), coroutineContext) {
            CompositionLocalProvider(LocalDeviceControls provides controls) {
                MeshmapTheme(UserSettings()) {
                    Box(Modifier.fillMaxSize()) {
                        StatusPlate(
                            state, MutableStateFlow(null), {}, emptyList(), {}, null, open, { open = !open }, {}, {}, {},
                            PlateRoom(Rect(0f, 0f, 305f, 700f), up = false, toLeft = false), Density(1f), twoColumns = false, onSize = {},
                        )
                    }
                }
            }
        }
        try {
            scene.frames()
            scene.check()
        } finally {
            scene.close()
        }
    }

    private suspend fun ImageComposeScene.tap(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
        frames()
    }

    /** Столько, чтобы плашка успела раскрыться. */
    private suspend fun ImageComposeScene.frames() = repeat(60) {
        render(time)
        time += 16_000_000
        delay(1)
    }

    private var time = 0L

    private companion object {
        val PLATE = Offset(30f, 20f)
        val FIRST = Offset(150f, 80f)
        val SECOND = Offset(150f, 168f)
    }
}
