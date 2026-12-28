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
    fun runsOnlyWhileMapTurns() = onGameScreen { session, camera, draw ->
        draw()
        assertFalse(session.compass, "север сверху")
        camera.nextFollow()
        draw()
        assertTrue(session.compass, "карта поворачивается за взглядом")
        camera.nextFollow()
        draw()
        assertFalse(session.compass, "снова север сверху")
    }

    @Test
    fun doesNotRedrawTheScreen() = onGameScreen { session, camera, draw ->
        camera.nextFollow()
        draw()
        val redrawn = (1..20).count {
            session.heading.value = it * 10.0
            delay(2)
            draw.isNeeded()
        }
        // Один кадр могут попросить часы, они идут раз в секунду.
        assertTrue(redrawn <= 1, "кадров из-за компаса: $redrawn")
    }

    private class Draw(private val scene: ImageComposeScene) {
        private var time = 0L

        suspend operator fun invoke() = repeat(FRAMES) {
            scene.render(time)
            time += FRAME_NS
            delay(1)
        }

        fun isNeeded(): Boolean = scene.hasInvalidations().also { if (it) scene.render(time) }
    }

    private fun onGameScreen(check: suspend (FakeSession, MapCamera, Draw) -> Unit) = runBlocking(Dispatchers.Swing) {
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
    }

    private companion object {
        const val WIDTH = 360
        const val HEIGHT = 720
        const val FRAMES = 30
        const val FRAME_NS = 16_000_000L
    }
}
