package app.meshmap.location

import android.view.Surface
import app.meshmap.geo.Pose
import app.meshmap.geo.turnBetween
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CompassTest {

    /** Показание с Asus, который стоял боком под углом 48° к столу. */
    private fun sideways(rotation: Int) = Pose(matrix(-0.23f, -0.34f, -0.52f, 0.75f), imageTop(rotation))

    @Test
    fun sidewaysPhoneShowsWhereTheFighterLooks() {
        val forward = assertNotNull(sideways(Surface.ROTATION_90).forward)
        // Обратная сторона экрана смотрит туда же, куда человек.
        assertEquals(0.0, turnBetween(159.0, forward), 3.0, "$forward")
    }

    @Test
    fun upsideDownPictureIsNotWatched() {
        assertNull(sideways(Surface.ROTATION_270).forward)
    }

    /** То же, что делает `SensorManager.getRotationMatrixFromVector`. */
    private fun matrix(x: Float, y: Float, z: Float, w: Float) = floatArrayOf(
        1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
        2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
        2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y),
    )
}
