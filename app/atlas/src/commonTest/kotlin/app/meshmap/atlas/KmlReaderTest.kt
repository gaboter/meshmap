package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Pin
import app.meshmap.geo.Polyline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import okio.Buffer

class KmlReaderTest {
    private fun kml(body: String) = """<?xml version="1.0"?><kml xmlns:gx="x"><Document><name>Поле</name>$body</Document></kml>"""

    private fun read(text: String) = KmlReader.read(Buffer().writeUtf8(text))

    @Test
    fun `drawings are read with their styles`() {
        val text = kml(
            """<Style id="red"><LineStyle><color>ff0000ff</color><width>4</width></LineStyle></Style>
            <StyleMap id="map"><Pair><key>normal</key><styleUrl>#red</styleUrl></Pair></StyleMap>
            <Placemark><name>Штаб</name><Point><coordinates>30.5,60.1,0</coordinates></Point></Placemark>
            <Placemark><styleUrl>#map</styleUrl><LineString><coordinates>30,60 31,61</coordinates></LineString></Placemark>
            <Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>30,60 31,60 31,61 30,60</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>""",
        )
        val drawing = read(text).drawing
        assertEquals(Pin(Place(60.1, 30.5), "Штаб"), drawing.pins.single())
        assertEquals(Polyline(listOf(Place(60.0, 30.0), Place(61.0, 31.0)), 0xFFFF0000, 4f), drawing.strokes.single())
        assertEquals(4, drawing.areas.single().edge.size)
    }

    @Test
    fun `rotated overlay turns counter clockwise`() {
        val corners = rotatedCorners(Bounds(-1.0, -2.0, 1.0, 2.0), counterClockwise = 90.0)
        assertEquals(-2.0, corners[0].lat, 1e-9)
        assertEquals(-1.0, corners[0].lon, 1e-9)
    }

    @Test
    fun `names with a prefix are read with and without its declaration`() {
        val body = """<GroundOverlay><Icon><href>a.png</href></Icon>
            <gx:LatLonQuad><coordinates>30,60 31,60 31,61 30,61</coordinates></gx:LatLonQuad></GroundOverlay>
            <Placemark><gx:Track><gx:coord>30 60 0</gx:coord><gx:coord>31 61 0</gx:coord></gx:Track></Placemark>"""
        for (text in listOf(kml(body), "<kml><Document>$body</Document></kml>")) {
            val drawing = read(text).drawing
            assertEquals(listOf(Place(61.0, 30.0), Place(61.0, 31.0), Place(60.0, 31.0), Place(60.0, 30.0)), drawing.images.single().corners)
            assertEquals(listOf(Place(60.0, 30.0), Place(61.0, 31.0)), drawing.strokes.single().places)
        }
    }

    @Test
    fun `text is put together from its pieces`() {
        val name = read("<kml><Document><name> Лес &amp; <![CDATA[<поле>]]> &#1071;<!-- нет --></name></Document></kml>").name
        assertEquals("Лес & <поле> Я", name)
    }

    /** Одни системы такой файл не читают, другие пропускают сущность. Главное, чтобы содержимое не попало в карту. */
    @Test
    fun `entities of the file are not expanded`() {
        val text = """<!DOCTYPE kml [<!ENTITY a "внутри"><!ENTITY b SYSTEM "file:///etc/hosts">]>
            <kml><Document><name>Имя &a;&b;</name></Document></kml>"""
        val name = try {
            read(text).name.orEmpty()
        } catch (_: Exception) {
            ""
        }
        assertFalse("внутри" in name || "localhost" in name)
    }

    @Test
    fun `broken and endless files are refused`() {
        assertFails { read("<kml><Document></kml>") }
        assertFails { read("") }
        assertFails { read("<a>".repeat(5_000) + "</a>".repeat(5_000)) }
    }
}
