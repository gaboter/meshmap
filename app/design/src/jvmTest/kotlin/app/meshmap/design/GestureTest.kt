package app.meshmap.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.meshmap.preferences.UserSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

/** Экран 400×800, одна точка макета равна одному пикселю. */
class GestureTest {
    private var dismissed = 0
    private var outside = 0
    private var deleted = 0
    private var top = 0f

    @Test
    fun `Шторку утягивают вниз за палочку`() = scene({ Sheet(300) }) {
        drag(from = Offset(200f, 456f), by = Offset(0f, 200f))
        assertEquals(1, dismissed)
    }

    @Test
    fun `Чуть сдвинутая шторка возвращается`() = scene({ Sheet(300) }) {
        val before = top
        drag(from = Offset(200f, 456f), by = Offset(0f, 60f))
        assertEquals(0, dismissed)
        assertEquals(before, top)
    }

    @Test
    fun `Шторку тянут и за содержимое`() = scene({ Sheet(300) }) {
        drag(from = Offset(200f, 600f), by = Offset(0f, 190f))
        assertEquals(1, dismissed)
    }

    @Test
    fun `Длинная шторка поднимается, а потом прокручивается`() = scene({ Sheet(2_000, rest = 0.5f) }) {
        assertEquals(448f, top)
        drag(from = Offset(200f, 700f), by = Offset(0f, -500f))
        assertTrue(top <= 48f, "верх списка на $top")
        assertEquals(0, dismissed)
    }

    @Test
    fun `Вокруг карточки бойца карта остаётся живой`() = scene({
        Box(Modifier.fillMaxSize().clickable { outside++ })
        MapSheet({ dismissed++ }, onTapOutside = null) { Box(Modifier.fillMaxWidth().height(300.dp)) }
    }) {
        tap(Offset(200f, 100f))
        assertEquals(0, dismissed)
        assertEquals(1, outside)
    }

    @Test
    fun `Нажатие мимо шторки закрывает её`() = scene({ Sheet(300) }) {
        tap(Offset(200f, 100f))
        assertEquals(1, outside)
    }

    @Test
    fun `Под сдвинутой строкой открывается кнопка удаления`() {
        val swiped = SwipedRow()
        scene({ Row(swiped) }) {
            tap(Offset(350f, 40f))
            assertEquals(0, deleted)

            drag(from = Offset(300f, 40f), by = Offset(-80f, 0f))
            assertEquals("a", swiped.key)
            tap(Offset(100f, 40f))
            assertEquals(null, swiped.key)

            drag(from = Offset(300f, 40f), by = Offset(-80f, 0f))
            tap(Offset(350f, 40f))
            assertEquals(1, deleted)
            assertEquals(null, swiped.key)
        }
    }

    @Test
    fun `Слегка задетая строка не открывается`() {
        val swiped = SwipedRow()
        scene({ Row(swiped) }) {
            drag(from = Offset(300f, 40f), by = Offset(-40f, 0f))
            assertEquals(null, swiped.key)
        }
    }

    @Test
    fun `Палец выбирает ближайшую ступень`() {
        assertEquals(0f, stepAt(0f, step = 50f, count = 7))
        assertEquals(3f, stepAt(175f, step = 50f, count = 7))
        assertEquals(6f, stepAt(900f, step = 50f, count = 7))
    }

    @Composable
    private fun Sheet(height: Int, rest: Float = 1f) = MapSheet({ dismissed++ }, { outside++ }, rest = rest) {
        Box(Modifier.fillMaxWidth().height(height.dp).onGloballyPositioned { top = it.positionInRoot().y })
    }

    @Composable
    private fun Row(swiped: SwipedRow) = SwipeRow("a", swiped, { deleted++ }) { ListRow("Запись", Modifier.height(80.dp)) }

    private fun scene(content: @Composable () -> Unit, test: suspend Hand.() -> Unit) = runBlocking {
        val scene = ImageComposeScene(400, 800, Density(1f), coroutineContext) {
            MeshmapTheme(UserSettings()) { Box(Modifier.fillMaxSize()) { content() } }
        }
        try {
            Hand(scene).run {
                rest()
                test()
            }
        } finally {
            scene.close()
        }
    }

    /** Палец: двигается медленно, чтобы решало место, а не бросок. */
    private class Hand(private val scene: ImageComposeScene) {
        private var time = 0L

        suspend fun tap(at: Offset) {
            send(PointerEventType.Press, at)
            send(PointerEventType.Release, at)
            rest()
        }

        suspend fun drag(from: Offset, by: Offset) {
            send(PointerEventType.Press, from)
            repeat(STEPS) { send(PointerEventType.Move, from + by * ((it + 1f) / STEPS)) }
            repeat(10) { send(PointerEventType.Move, from + by) }
            send(PointerEventType.Release, from + by)
            rest()
        }

        suspend fun rest() = repeat(60) { frame() }

        private suspend fun send(type: PointerEventType, at: Offset) {
            scene.sendPointerEvent(type, at, timeMillis = time, type = PointerType.Touch)
            frame()
        }

        private suspend fun frame() {
            scene.render(time * 1_000_000)
            time += 16
            yield()
        }
    }
}

private const val STEPS = 40
