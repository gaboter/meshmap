package app.meshmap.design

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import app.meshmap.preferences.UserSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** Экран 393×873, одна точка макета равна одному пикселю. */
class TouchTest {
    private val seen = mutableListOf<String>()
    private var time = 0L

    @Test
    fun `Короткое нажатие возвращает на шаг назад`() = backButton {
        press(BUTTON, ms = 100)
        assertEquals(listOf("уходим", "назад"), seen)
    }

    @Test
    fun `Три секунды удержания возвращают на карту`() = backButton {
        press(BUTTON, ms = 3_200)
        assertEquals(listOf("уходим", "карта"), seen)
    }

    @Test
    fun `Отпустили раньше трёх секунд, и ничего не произошло`() = backButton {
        press(BUTTON, ms = 2_500)
        assertEquals(emptyList(), seen)
        press(BUTTON, ms = 100)
        assertEquals(listOf("уходим", "назад"), seen)
    }

    @Test
    fun `Движение от края достаётся телефону`() = surface {
        drag(from = Offset(200f, 5f), by = Offset(0f, 200f))
        drag(from = Offset(200f, 868f), by = Offset(0f, -200f))
        assertEquals(emptyList(), seen)
        drag(from = Offset(200f, 400f), by = Offset(0f, 100f))
        assertEquals(listOf("сдвиг"), seen)
    }

    @Test
    fun `Нажатие у края остаётся нажатием`() = surface {
        press(Offset(200f, 5f), ms = 50)
        assertEquals(listOf("нажатие"), seen)
    }

    private fun backButton(check: suspend ImageComposeScene.() -> Unit) = screen(check) {
        CompositionLocalProvider(LocalToMap provides { seen += "карта" }) {
            BackButton({ seen += "назад" }, beforeLeaving = { seen += "уходим" })
        }
    }

    private fun surface(check: suspend ImageComposeScene.() -> Unit) = screen(check) {
        Box(
            Modifier.fillMaxSize().yieldToSystemGestures()
                .pointerInput(Unit) { detectTapGestures { seen += "нажатие" } }
                .pointerInput(Unit) { detectDragGestures(onDragStart = { seen += "сдвиг" }) { _, _ -> } },
        )
    }

    private fun screen(check: suspend ImageComposeScene.() -> Unit, content: @Composable () -> Unit) = runBlocking {
        val scene = ImageComposeScene(393, 873, Density(1f), coroutineContext) { MeshmapTheme(UserSettings()) { content() } }
        try {
            scene.wait(100)
            scene.check()
        } finally {
            scene.close()
        }
    }

    private suspend fun ImageComposeScene.press(at: Offset, ms: Int) {
        touch(PointerEventType.Press, at)
        wait(ms)
        touch(PointerEventType.Release, at)
        wait(300)
    }

    private suspend fun ImageComposeScene.drag(from: Offset, by: Offset) {
        touch(PointerEventType.Press, from)
        repeat(10) {
            touch(PointerEventType.Move, from + by * ((it + 1) / 10f))
            wait(16)
        }
        touch(PointerEventType.Release, from + by)
        wait(100)
    }

    private fun ImageComposeScene.touch(type: PointerEventType, at: Offset) =
        sendPointerEvent(type, at, timeMillis = time / 1_000_000, type = PointerType.Touch)

    private suspend fun ImageComposeScene.wait(ms: Int) = repeat(ms / 16 + 1) {
        render(time)
        time += 16_000_000
        delay(1)
    }

    private companion object {
        val BUTTON = Offset(30f, 30f)
    }
}
