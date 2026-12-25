package app.meshmap.feature.maps

import app.meshmap.engine.Place
import app.meshmap.geo.Drawing
import app.meshmap.geo.GroundImage
import app.meshmap.geo.Mercator
import app.meshmap.geo.Pin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlacementTest {

    private val placement = Placement(x = 0.5, y = 0.5, width = 0.02, aspect = 2.0, turn = 0.0)

    private fun xy(place: Place) = Mercator.x(place.lon) to Mercator.y(place.lat)

    private fun assertNear(expected: Pair<Double, Double>, actual: Pair<Double, Double>) {
        assertEquals(expected.first, actual.first, 1e-9)
        assertEquals(expected.second, actual.second, 1e-9)
    }

    @Test
    fun corners_go_clockwise_from_top_left() {
        assertNear(0.49 to 0.495, xy(placement.corners[0]))
        assertNear(0.51 to 0.495, xy(placement.corners[1]))
        val turned = placement.copy(turn = 90.0)
        assertNear(0.505 to 0.49, xy(turned.corners[0]))
    }

    @Test
    fun opposite_corner_stays_when_resizing() {
        val turned = placement.copy(turn = 30.0)
        val before = xy(turned.corners[Corner.TopLeft.ordinal])
        val (x, y) = xy(turned.corners[Corner.BottomRight.ordinal])
        val bigger = turned.resized(Corner.BottomRight, x + (x - before.first), y + (y - before.second))
        assertEquals(0.04, bigger.width, 1e-9)
        assertNear(before, xy(bigger.corners[Corner.TopLeft.ordinal]))
    }

    @Test
    fun top_faces_the_finger() {
        assertEquals(90.0, placement.facing(0.6, 0.5).turn, 1e-9)
        assertEquals(0.0, placement.facing(0.5, 0.4).turn, 1e-9)
        assertEquals(180.0, placement.facing(0.5, 0.6).turn, 1e-9)
    }

    private fun drawing(vararg frames: Placement) = Drawing(frames.map { GroundImage("a", it.corners) })

    private fun assertNear(expected: Placement, actual: Placement) {
        assertNear(expected.x to expected.y, actual.x to actual.y)
        assertEquals(expected.width, actual.width, 1e-9)
        assertEquals(expected.aspect, actual.aspect, 1e-6)
        assertEquals(expected.turn, actual.turn, 1e-6)
    }

    @Test
    fun single_picture_is_framed_by_its_own_edges() {
        val turned = placement.copy(turn = 30.0)
        assertNear(turned, assertNotNull(frameOf(drawing(turned))))
    }

    @Test
    fun many_parts_share_one_frame() {
        val frame = assertNotNull(frameOf(drawing(placement, placement.moved(0.02, 0.0))))
        assertNear(Placement(x = 0.51, y = 0.5, width = 0.04, aspect = 4.0, turn = 0.0), frame)
        val mixed = drawing(placement).copy(pins = listOf(Pin(Mercator.place(0.5, 0.515), "Штаб")))
        assertNear(Placement(x = 0.5, y = 0.505, width = 0.02, aspect = 1.0, turn = 0.0), assertNotNull(frameOf(mixed)))
    }

    @Test
    fun lone_pin_still_has_a_frame() {
        val frame = assertNotNull(frameOf(Drawing(pins = listOf(Pin(Mercator.place(0.5, 0.5), "Штаб")))))
        assertTrue(frame.width > 0 && frame.height > 0)
        assertNull(frameOf(Drawing()))
    }

    @Test
    fun move_leads_from_the_old_frame_to_the_new_one() {
        val home = placement.copy(turn = 10.0)
        val next = home.moved(0.1, -0.05).scaled(1.7).turned(300.0)
        val move = assertNotNull(next.moveFrom(home))
        next.corners.zip(move.applyTo(drawing(home)).images.single().corners).forEach { (wanted, got) -> assertNear(xy(wanted), xy(got)) }
        assertNear(next, home.movedBy(move))
    }

    @Test
    fun untouched_frame_is_not_a_move() {
        assertNull(placement.moveFrom(placement))
    }
}
