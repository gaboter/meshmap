package app.meshmap.preview

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.meshmap.design.MeshmapTheme
import app.meshmap.feature.game.GameScreen
import app.meshmap.feature.game.LocalDeviceControls
import app.meshmap.map.MapCamera
import app.meshmap.preferences.UserSettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing

/** Компас присылает направление десятки раз в секунду. Если он будит экран, телефон греется. */
class CompassTest {

    @Test
    fun knowsWhenTheMapIsWatched() {
        val session = onGameScreen { session, _, draw ->
            draw()
            assertTrue(session.watched, "карта на экране")
        }
        assertFalse(session.watched, "карту закрыли")
    }

    @Test
    fun doesNotRedrawTheScreen(): Unit = onGameScreen { session, camera, draw ->
        camera.nextFollow()
        draw()
        val redrawn = (1..TURNS).count {
            session.heading.value = it * 10.0
            delay(2)
            draw.isNeeded()
        }
        // Подписался бы экран на компас, кадр нужен был бы после каждого поворота. Два-три раза его просят часы и загрузка.
        assertTrue(redrawn < TURNS / 2, "кадров на $TURNS поворотов: $redrawn")
    }.let {}

    private class Draw(private val scene: ImageComposeScene) {
        private var time = 0L

        /** Рисует, пока экран не успокоится: на загруженном компьютере данные и движения приходят позже. */
        suspend operator fun invoke() {
            var quiet = 0
            repeat(MOST_FRAMES) {
                if (quiet == QUIET_FRAMES) return
                quiet = if (scene.hasInvalidations()) 0 else quiet + 1
                scene.render(time)
                time += FRAME_NS
                delay(2)
            }
            error("экран не успокоился")
        }

        fun isNeeded(): Boolean = scene.hasInvalidations().also { if (it) scene.render(time) }
    }

    private fun onGameScreen(check: suspend (FakeSession, MapCamera, Draw) -> Unit): FakeSession = runBlocking(Dispatchers.Swing) {
        val session = FakeSession(snapshot(game))
        val camera = MapCamera()
        val model = game(session, camera = camera)
        val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f), coroutineContext) {
            CompositionLocalProvider(LocalLifecycleOwner provides AlwaysResumed, LocalDeviceControls provides NoDevices(worksInBackground = true)) {
                MeshmapTheme(UserSettings()) { GameScreen(model, {}, {}, {}, {}) }
            }
        }
        try {
            check(session, camera, Draw(scene))
        } finally {
            scene.close()
        }
        session
    }

    private companion object {
        const val TURNS = 20
        const val WIDTH = 360
        const val HEIGHT = 720
        const val QUIET_FRAMES = 60
        const val MOST_FRAMES = 3_000
        const val FRAME_NS = 16_000_000L
    }
}
