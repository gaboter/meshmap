package app.meshmap.geo

import app.meshmap.geo.Pose.Edge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GazeTest {
    private val gaze = Gaze()

    /**
     * Человек повернулся на [body] градусов от севера. Телефон перед ним поднят от стола на [tilt]:
     * 0 лежит экраном вверх, 90 стоит экраном к груди, −90 висит экраном наружу.
     */
    private fun pose(body: Double, tilt: Double, top: Edge = Edge.Top): Pose {
        val (turn, lift) = listOf(body, tilt).map { it * PI / 180 }
        val ahead = listOf(sin(turn), cos(turn), 0.0)
        val right = listOf(cos(turn), -sin(turn), 0.0)
        val sky = listOf(0.0, 0.0, 1.0)
        val imageTop = ahead.zip(sky) { a, up -> a * cos(lift) + up * sin(lift) }
        val screen = ahead.zip(sky) { a, up -> up * cos(lift) - a * sin(lift) }
        val back = listOf(right, imageTop).map { axis -> axis.map { -it } }
        val (x, y) = when (top) {
            Edge.Top -> right to imageTop
            Edge.Right -> imageTop to back[0]
            Edge.Bottom -> back[0] to back[1]
            Edge.Left -> back[1] to right
        }
        return Pose(FloatArray(9) { listOf(x, y, screen)[it % 3][it / 3].toFloat() }, top)
    }

    private fun hold(pose: Pose, watched: Boolean = true, course: Double? = null, seconds: Double = 0.1, declination: Double = 0.0) =
        gaze.turned(pose, seconds, declination, watched, course)

    private fun assertLooks(expected: Double, within: Double = 1.0) =
        assertEquals(0.0, turnBetween(expected, assertNotNull(gaze.degrees)), within, "смотрит на ${gaze.degrees}")

    @Test
    fun phone_in_the_hand_shows_where_the_fighter_looks() {
        for (top in Edge.entries) for (body in 0..350 step 50) for (tilt in -15..70 step 5) {
            assertEquals(0.0, turnBetween(body.toDouble(), assertNotNull(pose(body.toDouble(), tilt.toDouble(), top).forward)), 0.1, "$top $body $tilt")
        }
    }

    @Test
    fun nobody_looks_into_an_upright_or_overturned_screen() {
        for (tilt in listOf(-120.0, -90.0, -40.0, 85.0, 100.0, 180.0)) assertNull(pose(30.0, tilt).forward, "$tilt")
    }

    /** Горизонтальный подсумок на груди. Одни откидываются вниз, у других экран поднимают к себе. */
    @Test
    fun folding_the_phone_to_the_chest_does_not_turn_the_arrow() {
        val lifted = (0..110 step 5) + (110 downTo 0 step 5)
        val dropped = 0 downTo -110 step 5
        for (way in listOf(lifted, dropped)) for (watched in listOf(true, false)) for (tilt in way) {
            hold(pose(200.0, tilt.toDouble(), Edge.Right), watched)
            assertLooks(200.0)
        }
    }

    @Test
    fun fighter_with_the_phone_on_the_chest_turns_the_arrow() {
        hold(pose(10.0, 20.0))
        for (body in 10..190 step 10) hold(pose(body.toDouble(), 90.0), watched = false)
        assertLooks(190.0)
    }

    /** В подсумке телефон вверх ногами и экраном назад, и по нему самому вышло бы что угодно. */
    @Test
    fun steps_correct_the_phone_in_a_pouch() {
        hold(pose(0.0, 30.0))
        hold(pose(140.0, -100.0), watched = false)
        repeat(200) { hold(pose(140.0, -100.0), watched = false, course = 0.0) }
        assertLooks(0.0, within = 3.0)
        for (body in 140..230 step 10) hold(pose(body.toDouble(), -100.0), watched = false)
        assertLooks(90.0, within = 3.0)
    }

    @Test
    fun phone_taken_out_is_right_within_a_second() {
        repeat(5) { hold(pose(0.0, -100.0), watched = false, course = 270.0) }
        repeat(8) { hold(pose(90.0, 40.0)) }
        assertLooks(90.0, within = 1.5)
    }

    @Test
    fun walking_sideways_with_the_phone_in_hand_does_not_matter() {
        repeat(100) { hold(pose(45.0, 40.0), course = 135.0) }
        assertLooks(45.0)
    }

    @Test
    fun north_is_true_not_magnetic() {
        hold(pose(355.0, 40.0), declination = 11.0)
        assertLooks(6.0)
    }

    @Test
    fun nothing_is_known_until_the_phone_is_seen_or_carried_somewhere() {
        assertNull(hold(pose(10.0, 90.0), watched = false))
        assertNull(hold(pose(10.0, 90.0), watched = true))
        assertNotNull(hold(pose(10.0, 90.0), watched = false, course = 80.0))
        assertLooks(80.0)
    }
}
