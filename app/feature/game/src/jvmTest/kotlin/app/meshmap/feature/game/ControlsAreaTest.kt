package app.meshmap.feature.game

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals

class ControlsAreaTest {
    private var theme by mutableStateOf(100)
    private var chosen by mutableStateOf(100)
    private var area: Rect? = null

    /** При возврате из настроек тема уже новая, а состояние карты на один кадр старое. */
    @Test
    fun `Размер интерфейса сменили в настройках, экран для кнопок прежний`() {
        for ((before, after) in listOf(130 to 100, 100 to 130, 100 to 70)) {
            theme = after
            chosen = before
            val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f)) {
                CompositionLocalProvider(LocalDensity provides Density(theme / 100f)) {
                    ControlsArea(chosen) { now, _ -> area = now }
                }
            }
            try {
                scene.render(0)
                chosen = after
                repeat(3) { scene.render((it + 1) * FRAME_NS) }
            } finally {
                scene.close()
            }
            val now = checkNotNull(area)
            assertEquals(WIDTH.toFloat(), now.width, 1f, "$before → $after")
            assertEquals(HEIGHT.toFloat(), now.height, 1f, "$before → $after")
        }
    }

    private companion object {
        const val WIDTH = 360
        const val HEIGHT = 720
        const val FRAME_NS = 16_000_000L
    }
}
