package app.meshmap.preview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Pace
import app.meshmap.engine.SquadPace
import app.meshmap.feature.settings.PaceScreen
import app.meshmap.preferences.UserSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing

/** Капитан правит частоту обмена пальцем на настоящем экране. */
class PaceScreenTest {

    @Test
    fun severalSlidersAreAppliedTogetherAndAgain(): Unit = runBlocking(Dispatchers.Swing) {
        var shown by mutableStateOf(game.copy(captain = game.me, pace = SquadPace(Pace(30, 10, 5))))
        val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f), coroutineContext) {
            MeshmapTheme(UserSettings()) {
                PaceScreen(shown, onApply = { shown = shown.copy(pace = SquadPace(it, setBy = shown.me, setAt = 1)) }, onBack = {})
            }
        }
        var time = 0L
        suspend fun draw() = repeat(30) {
            scene.render(time)
            time += 16_000_000
            delay(1)
        }
        suspend fun tap(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
            draw()
        }
        try {
            draw()
            tap(FIRST_STEP, EVERY)
            tap(FIRST_STEP, DRIFT)
            tap(WIDTH / 2f, APPLY)
            assertEquals(Pace(15, 3, 5), shown.pace.rule)

            tap(WIDTH / 2f, EVERY)
            tap(WIDTH / 2f, APPLY)
            assertEquals(Pace(30, 3, 5), shown.pace.rule)
        } finally {
            scene.close()
        }
    }

    private companion object {
        const val WIDTH = 360
        const val HEIGHT = 720

        // Где на экране крайняя левая ступень, первые два ползунка и кнопка.
        const val FIRST_STEP = 40f
        const val EVERY = 140f
        const val DRIFT = 270f
        const val APPLY = 668f
    }
}
