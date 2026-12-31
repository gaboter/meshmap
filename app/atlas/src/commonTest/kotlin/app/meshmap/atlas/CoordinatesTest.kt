package app.meshmap.atlas

import app.meshmap.engine.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CoordinatesTest {

    @Test
    fun `usual ways to write coordinates`() {
        val expected = Place(60.125, 30.25)
        val ways = listOf(
            "60.125, 30.25", "60.125 30.25", "60,125 30,25", "60.125,30.25", "60,125; 30,25", "N60.125 E30.25", "60.125N 30.25E",
            "60.125° 30.25°", "60°7'30\" 30°15'0\"", "60°07′30″ с. ш. 30°15′00″ в. д.", "E30.25 N60.125", "  60.125,  30.25 ",
        )
        for (text in ways) {
            val place = assertNotNull(parseCoordinates(text), text)
            assertEquals(expected.lat, place.lat, 1e-9, text)
            assertEquals(expected.lon, place.lon, 1e-9, text)
        }
        assertEquals(Place(-33.5, -70.25), parseCoordinates("33.5S, 70.25W"))
        assertEquals(Place(-33.5, -70.25), parseCoordinates("-33.5, -70.25"))
    }

    @Test
    fun `addresses are not coordinates`() {
        for (text in listOf("Приозерск", "Ленина 5", "улица 1905 года", "95.0, 30.0", "60.1", "")) assertNull(parseCoordinates(text), text)
    }
}
