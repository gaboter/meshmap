package app.meshmap.map

import app.meshmap.engine.Place
import kotlinx.serialization.json.JsonPrimitive

/** Свойства фигур. По ним рисуют и слои из [sceneStyle], и слои, которые добавляет [MapBoard]. */
internal object Facts {
    const val IMAGE = "image"
    const val LABEL = "label"
    const val VITALS = "vitals"
    const val SIDE = "side"
    const val GAP = "gap"
    const val HEADING = "heading"
    const val COLOR = "color"
    const val FILL = "fill"
    const val WIDTH = "width"
    const val TITLE = "title"
    const val HALO = "halo"
}

/** Фигура на карте, уже текстом: в Swift весь набор уходит одной строкой. */
internal class Shape(val json: String)

internal fun pointShape(place: Place, vararg facts: Pair<String, Any?>): Shape =
    shape("Point", facts) { addPlace(place) }

internal fun lineShape(places: List<Place>, vararg facts: Pair<String, Any?>): Shape =
    shape("LineString", facts) { addPlaces(places) }

internal fun linesShape(lines: List<List<Place>>, vararg facts: Pair<String, Any?>): Shape =
    shape("MultiLineString", facts) { addAll(lines) { addPlaces(it) } }

/** Зона без дыр. [edge] замыкается сама. */
internal fun areaShape(edge: List<Place>, vararg facts: Pair<String, Any?>): Shape =
    shape("Polygon", facts) { addAll(listOf(edge + edge.first())) { addPlaces(it) } }

internal fun collection(shapes: List<Shape>): String = buildString {
    append("""{"type":"FeatureCollection","features":""")
    addAll(shapes) { append(it.json) }
    append('}')
}

/** Чего нет (`null`), того нет и в свойствах. */
private fun shape(type: String, facts: Array<out Pair<String, Any?>>, coordinates: StringBuilder.() -> Unit) = Shape(
    buildString {
        append("""{"type":"Feature","geometry":{"type":"""").append(type).append("""","coordinates":""")
        coordinates()
        append("""},"properties":{""")
        facts.filter { it.second != null }.forEachIndexed { index, (name, value) ->
            if (index > 0) append(',')
            append('"').append(name).append("\":")
            append(if (value is Number) value.toString() else JsonPrimitive(value.toString()).toString())
        }
        append("}}")
    },
)

// Не append: у StringBuilder уже есть такой для чего угодно, и он вписал бы сюда toString().
private fun StringBuilder.addPlace(place: Place) {
    append('[').append(place.lon).append(',').append(place.lat).append(']')
}

private fun StringBuilder.addPlaces(places: List<Place>) = addAll(places) { addPlace(it) }

private inline fun <T> StringBuilder.addAll(all: List<T>, one: StringBuilder.(T) -> Unit) {
    append('[')
    all.forEachIndexed { index, item ->
        if (index > 0) append(',')
        one(item)
    }
    append(']')
}
