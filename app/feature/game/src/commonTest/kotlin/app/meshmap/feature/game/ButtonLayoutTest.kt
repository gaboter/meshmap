package app.meshmap.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import app.meshmap.preferences.Spot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ButtonLayoutTest {
    /** Экран 360×800, сверху 30 точек занимает вырез камеры. */
    private val upright = Rect(0f, 30f, 360f, 800f)
    private val sideways = Rect(0f, 0f, 800f, 360f)

    private fun set(states: Int = 3, scale: Float = 1f) = ControlSet(List(states) { it }, zoom = true, Size(90f, 40f) * scale, scale)

    private fun places(set: ControlSet, area: Rect, moved: Map<String, Spot> = emptyMap()) =
        arrange(usualPlaces(set, area, landscape = area.width > area.height), moved, area)

    private fun Map<MapControl, Rect>.corner(control: MapControl) = getValue(control).topLeft
    private fun state(id: Int) = MapControl.State(id)
    private val zoomGroup = listOf(MapControl.ZoomIn, MapControl.ZoomOut, MapControl.North)

    /** Числа из макета «Расположение кнопок». */
    @Test
    fun usual_places_match_the_mockup() {
        val tall = places(set(), upright)
        assertEquals(Offset(8f, 42f), tall.corner(MapControl.Plate))
        assertEquals(Offset(288f, 42f), tall.corner(MapControl.Settings))
        assertEquals(listOf(8f, 96f, 184f), (0..2).map { tall.corner(state(it)).x })
        assertEquals(Offset(272f, 700f), tall.corner(MapControl.Follow))
        assertEquals(listOf(351f, 411f, 471f), zoomGroup.map { tall.corner(it).y })
        assertEquals(setOf(304f), zoomGroup.map { tall.corner(it).x }.toSet())

        val wide = places(set(), sideways)
        assertEquals(Offset(712f, 8f), wide.corner(MapControl.Follow))
        assertEquals(listOf(272f, 184f, 96f), (0..2).map { wide.corner(state(it)).y })
        assertEquals(Offset(8f, 272f), wide.corner(MapControl.Settings))
        assertEquals(Offset(346f, 296f), wide.corner(MapControl.ZoomOut))
        assertEquals(Offset(406f, 296f), wide.corner(MapControl.ZoomIn))
        assertEquals(Offset(466f, 296f), wide.corner(MapControl.North))
    }

    /** Макеты «Карта · Кнопки состояния: много». */
    @Test
    fun new_buttons_go_in_rows_over_the_first() {
        val tall = places(set(states = 8), upright)
        assertEquals(listOf(Offset(8f, 612f), Offset(96f, 612f), Offset(184f, 612f), Offset(272f, 612f), Offset(8f, 524f)), (3..7).map { tall.corner(state(it)) })
        val wide = places(set(states = 8), sideways)
        assertEquals(listOf(Offset(624f, 272f), Offset(624f, 184f), Offset(624f, 96f), Offset(624f, 8f), Offset(536f, 272f)), (3..7).map { wide.corner(state(it)) })
    }

    @Test
    fun nothing_overlaps_at_any_size() {
        for (area in listOf(upright, sideways, Rect(0f, 0f, 320f, 640f), Rect(0f, 24f, 360f, 720f))) {
            for (scale in listOf(0.7f, 1f, 1.3f)) for (count in 0..10) {
                val moved = mapOf("state_1" to Spot(8f, 20f, fromRight = true, fromBottom = true), "plate" to Spot(0f, 0f, fromRight = true, fromBottom = true))
                for (own in listOf(emptyMap(), moved)) {
                    val all = places(set(count, scale), area, own).values.toList()
                    all.forEachIndexed { index, one ->
                        assertEquals(one, one.inside(area))
                        all.drop(index + 1).forEach { assertTrue(!one.overlaps(it), "$area $scale $count: $one $it") }
                    }
                }
            }
        }
    }

    /** Размеры раскрытой плашки из макетов: обычные места, перевёрнутые и горизонтальные. */
    @Test
    fun opened_plate_stops_before_the_buttons() {
        fun room(places: Map<MapControl, Rect>, area: Rect) =
            plateRoom(places.getValue(MapControl.Plate), places.filterKeys { it != MapControl.Plate && !it.isRound }.values, area)

        val usual = room(places(set(), upright), upright)
        assertEquals(Rect(8f, 42f, 280f, 692f), usual.place)
        assertEquals(696f, room(places(set(), sideways), sideways).place.width)

        val right = (0..2).associate { "state_$it" to Spot(8f, 108f + 88 * it, fromRight = true, fromBottom = true) }
        val up = room(places(set(), upright, right + ("plate" to Spot(8f, 20f, fromRight = false, fromBottom = true))), upright)
        assertTrue(up.up)
        assertEquals(Rect(8f, 38f, 264f, 780f), up.place)
    }

    @Test
    fun rearranging_moves_only_the_dragged_button() {
        val work = Rearranging(set(), upright, landscape = false, emptyMap())
        val before = work.places
        work.take(state(2))
        work.drag(state(2), Offset(85f, -92f))
        assertEquals(Offset(272f, 612f), work.pulled.place.topLeft)
        work.drop(state(2))
        assertEquals(setOf("state_2"), work.moved.keys)
        assertEquals(before - state(2), work.places - state(2))
        work.reset()
        assertEquals(before, work.places)
    }

    @Test
    fun moved_button_keeps_its_place() {
        val place = Rect(Offset(0f, 527f), Size(80f, 80f))
        val moved = mapOf("follow" to place.toSpot(upright))
        assertEquals(place, places(set(), upright, moved)[MapControl.Follow])
        assertEquals(place, places(set(scale = 1.3f), upright, moved)[MapControl.Follow])
    }

    @Test
    fun dropped_on_another_goes_to_the_nearest_free_place() {
        val taken = places(set(), upright).filterKeys { it != state(2) }
        val dropped = nearestFree(Rect(Offset(262f, 670f), Size(80f, 80f)), taken.values, upright)
        assertEquals(Offset(262f, 612f), dropped.topLeft)
    }

    @Test
    fun near_a_neighbour_the_button_is_pulled_and_lets_go() {
        val follow = Rect(Offset(272f, 700f), Size(80f, 80f))
        val near = pull(Rect(Offset(266f, 606f), Size(80f, 80f)), listOf(follow), upright)
        assertEquals(Offset(272f, 612f), near.place.topLeft)
        assertEquals(Rect(272f, 692f, 352f, 700f), assertNotNull(near.magnet))
        assertNull(pull(Rect(Offset(266f, 590f), Size(80f, 80f)), listOf(follow), upright).magnet)
    }
}
