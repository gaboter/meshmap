package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

class GeometryTest {

    private val view = Viewport(Place(60.0, 30.0), zoom = 15.0, bearing = 0.0, width = 1080, height = 2160, density = 3.0)

    private class Tiles(val loaded: Set<TileId>) : Coverage {
        override val changes = MutableStateFlow(0)
        override fun has(source: TileSource, tile: TileId) = tile in loaded
    }

    @Test
    fun screen_and_ground_are_inverse() {
        for (bearing in listOf(0.0, 37.0, 200.0)) {
            val turned = view.copy(bearing = bearing)
            val back = turned.toScreen(turned.toPlace(ScreenPoint(200.0, 1500.0)))
            assertEquals(200.0, back.x, 0.01)
            assertEquals(1500.0, back.y, 0.01)
        }
    }

    /** Иначе карта ехала бы за каждым дрожанием места и рисовалась без остановки. */
    @Test
    fun map_does_not_follow_a_trembling_place() {
        val near = view.toPlace(ScreenPoint(540.0 + 9, 1080.0))
        val far = view.toPlace(ScreenPoint(540.0 + 15, 1080.0))
        assertTrue(view.isAt(near, view.zoom, bearing = 359.8))
        assertFalse(view.isAt(far, view.zoom, view.bearing), "ушёл дальше")
        assertFalse(view.isAt(near, view.zoom, bearing = 1.0), "повернулся")
        assertFalse(view.isAt(near, view.zoom + 1, view.bearing), "другой масштаб")
    }

    @Test
    fun turned_map_shows_its_bearing_at_the_top() {
        val east = view.copy(bearing = 90.0).toScreen(Place(60.0, 30.001))
        assertEquals(540.0, east.x, 0.01)
        assertTrue(east.y < 1080)
    }

    @Test
    fun fitted_area_touches_the_padding() {
        val area = Bounds(59.99, 29.99, 60.01, 30.01)
        val zoom = Viewport.zoomToFit(area, 1080, 2160, 3.0, padding = 40.0)
        val fitted = view.copy(center = area.center, zoom = zoom)
        assertEquals(40.0, fitted.toScreen(Place(60.0, 29.99)).x, 0.5)
    }

    @Test
    fun grid_is_only_where_the_map_is_missing() {
        val all = view.bounds.tiles(14).toList()
        assertNull(buildGrid(view, TileSource.Map, Tiles(all.toSet())))
        assertNull(buildGrid(view, TileSource.Map, Tiles(setOf(TileId(12, all[0].x / 4, all[0].y / 4)) + all)))

        val grid = assertNotNull(buildGrid(view, TileSource.Map, Tiles(all.drop(1).toSet())))
        assertEquals(listOf(all.first()), grid.tiles)
        val side = grid.sideM / view.metersPerPixel / view.density
        assertTrue(side in 60.0..150.0, "сторона на экране $side")
    }

    @Test
    fun disabled_background_is_all_grid() {
        val grid = assertNotNull(buildGrid(view, null, Tiles(emptySet())))
        assertEquals(view.bounds.countTiles(14).toInt(), grid.tiles.size)
        assertTrue(grid.lines.isNotEmpty())
    }
}
