package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CourseTest {

    private val course = Course()

    /** Точка в метрах от начала пути. */
    private fun at(east: Double, north: Double) = Place(60.0 + north / 111_195, 30.0 + east / 55_597.5)

    private fun step(east: Double, north: Double, accuracy: Double = 5.0, walking: Boolean = false) =
        course.moved(at(east, north), accuracy, walking)

    @Test
    fun course_is_unknown_until_the_first_steps() {
        assertNull(step(0.0, 0.0))
        assertNull(step(4.0, 0.0))
        assertEquals(90.0, assertNotNull(step(12.0, 0.0)), 0.5)
    }

    @Test
    fun slow_walk_adds_up() {
        (0..30).forEach { step(0.0, -it * 0.5) }
        assertEquals(180.0, assertNotNull(course.degrees), 0.5)
    }

    @Test
    fun standing_keeps_the_last_course() {
        step(0.0, 0.0)
        step(20.0, 0.0)
        listOf(3.0 to 4.0, -5.0 to 2.0, 1.0 to -6.0).forEach { (east, north) -> step(20 + east, north) }
        assertEquals(90.0, assertNotNull(course.degrees), 0.5)
    }

    @Test
    fun trembling_within_a_poor_accuracy_is_not_a_walk() {
        step(0.0, 0.0, accuracy = 40.0)
        assertNull(step(30.0, 0.0, accuracy = 40.0))
    }

    @Test
    fun walker_looks_along_the_path() {
        // Место на ходу дрожит на полметра поперёк пути.
        (0..40).forEach { step(it * 1.4, if (it % 2 == 0) 0.5 else -0.5, accuracy = 30.0, walking = true) }
        assertEquals(90.0, assertNotNull(course.degrees), 6.0)
    }

    @Test
    fun course_follows_a_turn_within_ten_metres() {
        (0..20).forEach { step(it * 1.4, 0.0, walking = true) }
        val halfway = (1..4).map { step(28.0, it * 1.4, walking = true) }.last()
        assertTrue(assertNotNull(halfway) in 45.0..75.0, "на повороте $halfway")
        (5..8).forEach { step(28.0, it * 1.4, walking = true) }
        assertEquals(0.0, assertNotNull(course.degrees), 0.5)
    }

    @Test
    fun walker_who_stopped_keeps_the_course() {
        (0..20).forEach { step(it * 1.4, 0.0, walking = true) }
        listOf(3.0 to 4.0, -5.0 to 2.0, 1.0 to -6.0).forEach { (east, north) -> step(28 + east, north) }
        assertEquals(90.0, assertNotNull(course.degrees), 0.5)
    }

    @Test
    fun turn_is_counted_the_short_way() {
        assertEquals(2.0, turnBetween(359.0, 1.0), 1e-9)
        assertEquals(2.0, turnBetween(1.0, 359.0), 1e-9)
        assertEquals(180.0, turnBetween(0.0, 180.0), 1e-9)
        assertEquals(0.0, turnBetween(90.0, 90.0), 1e-9)
    }
}
