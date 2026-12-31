package app.meshmap.location

import okio.FileSystem
import okio.SYSTEM
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LastPlaceTest {

    private val disk = FileSystem.SYSTEM
    private val folder = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "last-place-${Random.nextLong()}"
    private val file = folder / "last-place"

    @AfterTest
    fun clean() {
        disk.deleteRecursively(folder)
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

    /** Файл старой версии должен прочитаться, а новый быть таким же. */
    @Test
    fun file_looks_the_same_as_before() {
        LastPlace(file).save(fix(10.5))
        assertEquals("10.5 -20.25 4.5 1000", disk.read(file) { readUtf8() })
    }

    @Test
    fun no_place_before_the_first_one_and_in_a_broken_file() {
        assertNull(LastPlace(file).read())
        disk.createDirectories(folder)
        disk.write(file) { writeUtf8("10.0 -20") }
        assertNull(LastPlace(file).read())
    }
}
