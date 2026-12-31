package app.meshmap.map

import app.meshmap.engine.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class GeoJsonTest {
    private val a = Place(lat = 55.5, lon = 37.5)
    private val b = Place(lat = 56.0, lon = 38.0)

    /** Заодно проверяет, что это вообще JSON. */
    private fun assertJson(expected: String, actual: String) =
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(actual))

    @Test
    fun emptyCollection() = assertJson("""{"type":"FeatureCollection","features":[]}""", collection(emptyList()))

    @Test
    fun pointKeepsOnlyKnownFacts() = assertJson(
        """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[37.5,55.5]},
            "properties":{"image":"day/label/\"Кот\"\\\n","heading":12.5}}]}""",
        collection(listOf(pointShape(a, "image" to "day/label/\"Кот\"\\\n", "side" to null, "heading" to 12.5))),
    )

    @Test
    fun areaClosesItself() = assertJson(
        """{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[37.5,55.5],[38.0,56.0],[37.5,55.5]]]},"properties":{}}""",
        areaShape(listOf(a, b)).json,
    )

    @Test
    fun severalLines() = assertJson(
        """{"type":"Feature","geometry":{"type":"MultiLineString","coordinates":[[[37.5,55.5],[38.0,56.0]],[[38.0,56.0],[37.5,55.5]]]},
            "properties":{"color":"rgba(1,2,3,1.0)"}}""",
        linesShape(listOf(listOf(a, b), listOf(b, a)), "color" to "rgba(1,2,3,1.0)").json,
    )
}
