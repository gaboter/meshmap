package app.meshmap.map

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import kotlin.test.Test
import kotlin.test.assertEquals

class MapCameraTest {

    private val moves = mutableListOf<String>()
    private val camera = MapCamera().apply {
        actions = object : MapCamera.Actions {
            override fun zoomBy(step: Double) = note("масштаб")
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
}
