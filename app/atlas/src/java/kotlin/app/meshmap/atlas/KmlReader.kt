package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Area
import app.meshmap.geo.Bounds
import app.meshmap.geo.Drawing
import app.meshmap.geo.GroundImage
import app.meshmap.geo.Pin
import app.meshmap.geo.Polyline
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Содержимое KML. Картинки пока названы так, как в самом файле. */
internal class Kml(val name: String?, val drawing: Drawing)

/** Читает из KML то, что можно нарисовать: картинки на земле, точки, линии и зоны. */
internal object KmlReader {
    private const val DEFAULT_LINE = 0xFFECEEEAL
    private const val DEFAULT_FILL = 0x33ECEEEAL
    private const val DEFAULT_WIDTH = 2f

    private class LineStyle(val color: Long?, val width: Float?, val fill: Long?)

    fun read(input: InputStream): Kml {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(input).documentElement
        val styles = readStyles(root)
        val images = root.all("GroundOverlay").mapNotNull(::readImage)
        val pins = mutableListOf<Pin>()
        val strokes = mutableListOf<Polyline>()
        val areas = mutableListOf<Area>()
        for (mark in root.all("Placemark")) {
            val style = mark.child("Style")?.let(::readStyle) ?: styles[mark.text("styleUrl")?.removePrefix("#")]
            val color = style?.color ?: DEFAULT_LINE
            mark.all("Point").mapNotNull { it.places().firstOrNull() }.mapTo(pins) { Pin(it, mark.text("name").orEmpty()) }
            val lines = mark.all("LineString").map { it.places() } + mark.all("gx:Track").map(::trackPlaces)
            lines.filter { it.size > 1 }.mapTo(strokes) { Polyline(it, color, style?.width ?: DEFAULT_WIDTH) }
            mark.all("Polygon").mapNotNull { it.all("outerBoundaryIs").firstOrNull()?.places() }.filter { it.size > 2 }
                .mapTo(areas) { Area(it, style?.fill ?: DEFAULT_FILL, color) }
        }
        val name = root.all("Document").firstOrNull()?.text("name")
        return Kml(name, Drawing(images, pins, strokes, areas))
    }

    private fun readImage(overlay: Element): GroundImage? {
        val file = overlay.child("Icon")?.text("href") ?: return null
        val corners = overlay.child("gx:LatLonQuad")?.places()?.takeIf { it.size >= 4 }
            // В KML углы идут против часовой стрелки от левого нижнего.
            ?.let { (bottomLeft, bottomRight, topRight, topLeft) -> listOf(topLeft, topRight, bottomRight, bottomLeft) }
            ?: overlay.child("LatLonBox")?.let(::boxCorners)
            ?: return null
        return GroundImage(file, corners)
    }

    private fun boxCorners(box: Element): List<Place>? {
        fun side(name: String) = box.text(name)?.toDoubleOrNull()
        val bounds = Bounds(side("south") ?: return null, side("west") ?: return null, side("north") ?: return null, side("east") ?: return null)
        return rotatedCorners(bounds, counterClockwise = side("rotation") ?: 0.0)
    }

    private fun readStyles(root: Element): Map<String, LineStyle> {
        val plain = root.all("Style").filter { it.hasAttribute("id") }.associate { it.getAttribute("id") to readStyle(it) }
        val mapped = root.all("StyleMap").mapNotNull { map ->
            val normal = map.all("Pair").firstOrNull { it.text("key") == "normal" } ?: return@mapNotNull null
            val style = normal.child("Style")?.let(::readStyle) ?: plain[normal.text("styleUrl")?.removePrefix("#")]
            style?.let { map.getAttribute("id") to it }
        }
        return plain + mapped
    }

    private fun readStyle(style: Element): LineStyle {
        val line = style.child("LineStyle")
        val area = style.child("PolyStyle")
        val fill = if (area?.text("fill") == "0") 0L else area?.text("color")?.let(::readColor)
        return LineStyle(line?.text("color")?.let(::readColor), line?.text("width")?.toFloatOrNull(), fill)
    }

    /** В KML цвет записан как прозрачность, синий, зелёный, красный. */
    private fun readColor(text: String): Long? {
        val value = text.trim().removePrefix("#").takeIf { it.length == 8 }?.toLongOrNull(16) ?: return null
        val red = value and 0xFF
        val blue = value shr 16 and 0xFF
        return (value and 0xFF00FF00) or (red shl 16) or blue
    }

    private fun trackPlaces(track: Element): List<Place> = track.all("gx:coord").mapNotNull { place(it.textContent.trim().split(' ')) }

    private fun Element.places(): List<Place> =
        all("coordinates").flatMap { it.textContent.trim().split(Regex("\\s+")) }.mapNotNull { place(it.split(',')) }

    private fun place(parts: List<String>): Place? {
        val lon = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val lat = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
        return Place(lat, lon).takeIf { lat in -90.0..90.0 && lon in -180.0..180.0 }
    }

    private fun Element.all(tag: String): List<Element> =
        getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }

    private fun Element.child(tag: String): Element? =
        generateSequence(firstChild, Node::getNextSibling).filterIsInstance<Element>().firstOrNull { it.tagName == tag }

    private fun Element.text(tag: String): String? = child(tag)?.textContent?.trim()?.ifEmpty { null }
}

/** Поворачивает прямоугольник вокруг его середины. Градус долготы короче градуса широты, это учтено. */
internal fun rotatedCorners(bounds: Bounds, counterClockwise: Double): List<Place> {
    val center = bounds.center
    val turn = counterClockwise * PI / 180
    val squeeze = cos(center.lat * PI / 180)
    val halfWidth = (bounds.east - bounds.west) / 2 * squeeze
    val halfHeight = (bounds.north - bounds.south) / 2
    return listOf(-1 to 1, 1 to 1, 1 to -1, -1 to -1).map { (right, up) ->
        val x = right * halfWidth
        val y = up * halfHeight
        Place(
            lat = center.lat + x * sin(turn) + y * cos(turn),
            lon = center.lon + (x * cos(turn) - y * sin(turn)) / squeeze,
        )
    }
}
