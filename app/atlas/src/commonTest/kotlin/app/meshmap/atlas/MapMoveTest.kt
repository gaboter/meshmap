package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Area
import app.meshmap.geo.Drawing
import app.meshmap.geo.GroundImage
import app.meshmap.geo.Mercator
import app.meshmap.geo.Pin
import app.meshmap.geo.Polyline
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals

class MapMoveTest {

    private val corners = listOf(Place(60.2, 30.0), Place(60.2, 30.4), Place(60.0, 30.4), Place(60.0, 30.0))
    private val drawing = Drawing(
        images = listOf(GroundImage("a", corners), GroundImage("b", corners.map { it.copy(lon = it.lon + 0.4) })),
        pins = listOf(Pin(corners[0], "Штаб")),
        strokes = listOf(Polyline(corners.take(2), 0xFF000000, 2f)),
        areas = listOf(Area(corners.drop(1), 0, 0)),
    )

    private fun distance(a: Place, b: Place) =
        hypot(Mercator.x(a.lon) - Mercator.x(b.lon), Mercator.y(a.lat) - Mercator.y(b.lat))

    @Test
    fun `quarter turn goes clockwise`() {
        // Ось вниз, поэтому восток после поворота по часовой стрелке становится югом.
        val (x, y) = MapMove(scale = 2.0, turn = 90.0, dx = 0.5, dy = 0.1).point(0.1, 0.0)
        assertEquals(0.5, x, 1e-12)
        assertEquals(0.3, y, 1e-12)
    }

    @Test
    fun `all parts move together`() {
        val moved = MapMove(scale = 1.5, turn = 30.0, dx = 0.01, dy = -0.02).applyTo(drawing)
        assertEquals(moved.images[0].corners[0], moved.pins[0].place)
        assertEquals(moved.images[0].corners.take(2), moved.strokes[0].places)
        assertEquals(moved.images[0].corners.drop(1), moved.areas[0].edge)
        // Соседние картинки по-прежнему стыкуются.
        assertEquals(0.0, distance(moved.images[0].corners[1], moved.images[1].corners[0]), 1e-12)
        assertEquals(1.5 * distance(corners[0], corners[2]), distance(moved.images[0].corners[0], moved.images[0].corners[2]), 1e-12)
        assertEquals("Штаб", moved.pins[0].title)
    }
}
