package app.meshmap.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SceneStyleTest {
    private val base = """
        {"version":8,"name":"x","glyphs":"asset://map/glyphs/{fontstack}/{range}.pbf",
        "sources":{"osm":{"type":"vector","tiles":["https://example.org/{z}/{x}/{y}"]}},
        "layers":[{"id":"open","type":"background"},{"id":"forest","type":"fill","source":"osm","source-layer":"land"},
        {"id":"road","type":"line","source":"osm","source-layer":"streets"}]}
    """
    private val style = sceneStyle(base, gridLine = "rgba(1,2,3,0.5)", gap = "rgba(4,5,6,1.0)")
    private val json = Json.parseToJsonElement(style.json).jsonObject
    private val layers = json.getValue("layers").jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.content

    @Test
    fun ourLayersSurroundTheMap() {
        assertEquals(
            listOf(
                "open", "gaps", "grid", "satellite", "forest", "road", "trails", "selection",
                "label-Right", "label-Left", "label-Below", "label-Above", "markers", "units", "vitals", "groups", "me",
            ),
            layers.map { it.text("id") },
        )
        assertEquals(listOf("forest", "road"), style.mapLayers)
    }

    @Test
    fun everyLayerHasItsSource() {
        val sources = json.getValue("sources").jsonObject.keys
        assertTrue(layers.mapNotNull { it.text("source") }.all { it in sources })
        assertEquals("asset://map/glyphs/{fontstack}/{range}.pbf", json.text("glyphs"))
    }

    @Test
    fun labelsStandAsideByTheirGap() {
        val left = layers.first { it.text("id") == "label-Left" }
        assertEquals("""["==",["get","side"],"Left"]""", left["filter"].toString())
        assertEquals(
            """["case",["==",["get","gap"],21.0],["literal",[-21.0,0.0]],["==",["get","gap"],32.0],["literal",[-32.0,0.0]],["literal",[-15.0,0.0]]]""",
            left.getValue("layout").jsonObject["icon-offset"].toString().replace("-0.0", "0.0"),
        )
    }
}
