package app.meshmap.location

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LastPlaceTest {

    private val folder = createTempDirectory("last-place").toFile()
    private val file = File(folder, "last-place")

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun fix(lat: Double, speed: Double = 0.0, course: Double? = null) =
        GpsFix(lat, lon = -20.25, accuracy = 4.5, speed, course, gpsTimeMs = 1_000)

    @Test
    fun last_place_survives_restart() {
        LastPlace(file).save(fix(10.0))
        LastPlace(file).save(fix(11.0))
        assertEquals(fix(11.0), LastPlace(file).read())
    }

    /** Место старое, и куда я шёл тогда, сейчас уже неважно. */
    @Test
    fun movement_is_not_remembered() {
        LastPlace(file).save(fix(10.0, speed = 2.0, course = 90.0))
        assertEquals(fix(10.0), LastPlace(file).read())
    }

    @Test
    fun no_place_before_the_first_one_and_in_a_broken_file() {
        assertNull(LastPlace(file).read())
        file.writeText("10.0 -20")
        assertNull(LastPlace(file).read())
    }
}
