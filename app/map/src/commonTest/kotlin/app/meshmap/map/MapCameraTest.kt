package app.meshmap.map

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Viewport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapCameraTest {

    private val moves = mutableListOf<String>()
    private val camera = MapCamera().apply {
        actions = object : MapCamera.Actions {
            override fun zoomBy(step: Double) = note("масштаб")
            override fun turnNorth() = note("север вверх")
            override fun show(place: Place) = note("показать ${place.lat}")
            override fun pan(place: Place) = note("сдвинуть ${place.lat}")
            override fun fit(bounds: Bounds) = note("вся область")
        }
    }

    private fun note(move: String) {
        moves += move
    }

    @Test
    fun map_goes_after_the_shown_one_without_a_new_zoom() {
        camera.show(Place(1.0, 0.0))
        camera.keepShowing(Place(1.0, 0.0))
        camera.zoomOut()
        camera.keepShowing(Place(2.0, 0.0))
        assertEquals(listOf("показать 1.0", "масштаб", "сдвинуть 2.0"), moves)
    }

    @Test
    fun map_moved_by_hand_stays_where_it_was_left() {
        camera.show(Place(1.0, 0.0))
        camera.draggedByHand()
        camera.keepShowing(Place(2.0, 0.0))
        assertEquals(listOf("показать 1.0"), moves)
    }

    @Test
    fun north_returns_without_moving_the_map() {
        camera.draggedByHand()
        camera.turnNorth()
        assertEquals(Follow.Off, camera.follow)
        assertEquals(listOf("север вверх"), moves)
    }

    @Test
    fun map_that_turns_after_me_keeps_following() {
        camera.nextFollow()
        assertTrue(camera.turned)
        camera.turnNorth()
        assertEquals(Follow.Place, camera.follow)
        assertFalse(camera.turned)
    }

    @Test
    fun map_is_turned_when_north_is_not_on_top() {
        fun turnedAt(bearing: Double) =
            MapCamera(Follow.Off, Viewport(Place(1.0, 0.0), 15.0, bearing, width = 360, height = 800, density = 1.0)).turned
        assertFalse(turnedAt(0.0))
        assertFalse(turnedAt(359.8))
        assertTrue(turnedAt(350.0))
    }

    @Test
    fun i_stay_in_the_middle_only_while_the_map_follows_me() {
        camera.caughtMe = true
        assertTrue(camera.carriesMe)
        camera.nextFollow()
        assertTrue(camera.carriesMe)
        camera.held = true
        assertFalse(camera.carriesMe)
        camera.held = false
        camera.draggedByHand()
        assertFalse(camera.carriesMe)
        camera.nextFollow()
        assertFalse(camera.carriesMe, "карта ещё не доехала")
    }
}
