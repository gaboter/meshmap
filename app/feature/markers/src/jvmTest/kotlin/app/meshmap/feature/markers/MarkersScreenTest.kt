package app.meshmap.feature.markers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.MarkerKind
import app.meshmap.markers.Choice
import app.meshmap.markers.MarkerKit
import app.meshmap.preferences.UserSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** Экран 393×873, одна точка макета равна одному пикселю. Места взяты с макетов 26–28а. */
class MarkersScreenTest {
    private val flag = Choice.Own("1", "Штаб")
    private val infantry = Choice.Common(MarkerKind.Infantry)
    private val danger = Choice.Common(MarkerKind.Danger)
    private val ammo = Choice.Common(MarkerKind.Ammo)
    private var kit by mutableStateOf(MarkerKit.Default.add(flag))

    @Test
    fun `нажатие ничего не переносит`() = screen {
        val before = kit
        press(TOP); release(TOP)
        press(FIRST_IN_LIST); release(FIRST_IN_LIST)
        assertEquals(before, kit)
    }

    @Test
    fun `метки колеса меняются местами`() = screen {
        drag(TOP, BOTTOM)
        assertEquals(listOf<Choice>(danger, infantry), listOf(kit.wheel[0], kit.wheel[4]))
    }

    @Test
    fun `метку уводят с колеса вниз`() = screen {
        drag(TOP, ZONE)
        assertEquals(7, kit.wheel.size)
        assertEquals(listOf(infantry, flag), kit.spare)
    }

    @Test
    fun `метка из списка занимает чужое место`() = screen {
        drag(FIRST_IN_LIST, TOP)
        assertEquals(flag, kit.wheel.first())
        assertEquals(listOf<Choice>(infantry), kit.spare)
    }

    @Test
    fun `метка из списка встаёт на пустое место`() {
        kit = MarkerKit.Default.toSpare(ammo)
        screen {
            drag(FIRST_IN_LIST, LAST_SLOT)
            assertEquals(MarkerKit.Default, kit)
        }
    }

    @Test
    fun `мимо колеса ничего не меняется`() = screen {
        val before = kit
        drag(FIRST_IN_LIST, HEADER)
        drag(TOP, HEADER)
        assertEquals(before, kit)
    }

    private fun screen(check: suspend ImageComposeScene.() -> Unit) = runBlocking {
        val scene = ImageComposeScene(393, 873, Density(1f), coroutineContext) {
            MeshmapTheme(UserSettings()) { MarkersScreen(kit, emptyMap(), { kit = it }, {}, {}, {}, {}) }
        }
        try {
            scene.frames()
            scene.check()
        } finally {
            scene.close()
        }
    }

    private suspend fun ImageComposeScene.drag(from: Offset, to: Offset) {
        press(from)
        delay(LONG_PRESS_MS)
        frames()
        for (step in 1..STEPS) {
            sendPointerEvent(PointerEventType.Move, from + (to - from) * (step / STEPS.toFloat()), type = PointerType.Touch)
            frames()
        }
        release(to)
    }

    private suspend fun ImageComposeScene.press(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        frames()
    }

    private suspend fun ImageComposeScene.release(at: Offset) {
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
        frames()
    }

    private suspend fun ImageComposeScene.frames() = repeat(4) {
        render(System.nanoTime())
        delay(1)
    }

    private companion object {
        val TOP = Offset(196f, 170f)
        val BOTTOM = Offset(196f, 390f)
        val LAST_SLOT = Offset(120f, 190f)
        val HEADER = Offset(250f, 45f)
        val ZONE = Offset(200f, 600f)
        val FIRST_IN_LIST = Offset(70f, 650f)
        const val LONG_PRESS_MS = 600L
        const val STEPS = 5
    }
}
