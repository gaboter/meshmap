package app.meshmap.map

import app.meshmap.geo.TileSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Наши слои и их источники. Кроме подписей и знаков состояния, имя у слоя и источника одно. */
internal object Layers {
    const val GAPS = "gaps"
    const val GRID = "grid"
    const val SATELLITE = "satellite"
    const val TRAILS = "trails"
    const val SELECTION = "selection"
    const val MARKERS = "markers"
    const val UNITS = "units"
    const val VITALS = "vitals"
    const val GROUPS = "groups"
    const val ME = "me"
    const val LABEL = "label"
}

private const val SATELLITE_URL = "https://tiles.versatiles.org/tiles/satellite-raster/{z}/{x}/{y}"

/** Стиль темы, в который уже вписаны наши слои. [mapLayers]: слои самой карты, их прячут, когда включён спутник. */
internal class SceneStyle(val json: String, val mapLayers: List<String>)

/** Снизу вверх: основа, сетка, спутник, карта, а над ними всё наше. Свои карты игрока встают потом под следы. */
internal fun sceneStyle(base: String, gridLine: String, gap: String): SceneStyle {
    val style = Json.parseToJsonElement(base).jsonObject
    val (grounds, map) = style.getValue("layers").jsonArray.partition { it.jsonObject["type"]?.jsonPrimitive?.content == "background" }
    val layers = grounds + ground(gridLine, gap) + map + scene()
    val sources = style.getValue("sources").jsonObject + ownSources()
    return SceneStyle(
        json = JsonObject(style + mapOf("sources" to JsonObject(sources), "layers" to JsonArray(layers))).toString(),
        mapLayers = map.map { it.jsonObject.getValue("id").jsonPrimitive.content },
    )
}

private fun ownSources(): Map<String, JsonElement> {
    val shapes = with(Layers) { listOf(GAPS, GRID, TRAILS, SELECTION, MARKERS, UNITS, GROUPS, ME) }
    val empty = obj("type" to "geojson", "data" to obj("type" to "FeatureCollection", "features" to list()))
    val satellite = obj(
        "type" to "raster", "tiles" to list(SATELLITE_URL), "tileSize" to 512, "maxzoom" to TileSource.Satellite.maxZoom,
    )
    return shapes.associateWith { empty } + (Layers.SATELLITE to satellite)
}

private fun ground(gridLine: String, gap: String) = listOf(
    layer(Layers.GAPS, "fill", paint = obj("fill-color" to gap)),
    layer(Layers.GRID, "line", paint = obj("line-color" to gridLine, "line-width" to 1)),
    layer(Layers.SATELLITE, "raster", layout = obj("visibility" to "none")),
)

private fun scene() = buildList {
    add(
        layer(
            Layers.TRAILS, "line",
            layout = obj("line-cap" to "butt", "line-join" to "round"),
            paint = obj("line-color" to get(Facts.COLOR), "line-width" to TRAIL_WIDTH),
        ),
    )
    add(signs(Layers.SELECTION))
    LabelSide.entries.forEach { add(labels(it)) }
    add(signs(Layers.MARKERS))
    add(drops(Layers.UNITS))
    // Капли поворачиваются вместе с картой, а знаки состояния стоят ровно, поэтому слой у них свой.
    add(signs(Layers.VITALS, Layers.UNITS, image = Facts.VITALS, filter = list("has", Facts.VITALS)))
    add(signs(Layers.GROUPS))
    // Я поверх всех: внутри одного слоя карта сама решает, кто выше. И поворачиваюсь я чаще остальных.
    add(drops(Layers.ME, paint = obj("icon-opacity-transition" to obj("duration" to 0, "delay" to 0))))
}

private fun signs(
    id: String,
    source: String = id,
    image: String = Facts.IMAGE,
    filter: JsonArray? = null,
    more: JsonObject = obj(),
    paint: JsonObject = obj(),
) = layer(
    id, "symbol", source, filter,
    layout = JsonObject(obj("icon-image" to get(image), "icon-allow-overlap" to true, "icon-ignore-placement" to true) + more),
    paint = paint,
)

private fun drops(id: String, paint: JsonObject = obj()) =
    signs(id, more = obj("icon-rotate" to get(Facts.HEADING), "icon-rotation-alignment" to "map"), paint = paint)

private fun labels(side: LabelSide): JsonObject {
    val (anchor, x, y) = when (side) {
        LabelSide.Right -> Triple("left", 1f, 0f)
        LabelSide.Left -> Triple("right", -1f, 0f)
        LabelSide.Below -> Triple("top", 0f, 1f)
        LabelSide.Above -> Triple("bottom", 0f, -1f)
    }
    fun offset(gap: Float) = list("literal", list(x * gap, y * gap))
    fun gapIs(gap: Float) = list("==", get(Facts.GAP), gap)
    return signs(
        "${Layers.LABEL}-${side.name}", Layers.UNITS, image = Facts.LABEL,
        filter = list("==", get(Facts.SIDE), side.name),
        more = obj(
            "icon-anchor" to anchor,
            "icon-offset" to list(
                "case",
                gapIs(MapScene.NOSE_GAP), offset(MapScene.NOSE_GAP),
                gapIs(MapScene.RING_GAP), offset(MapScene.RING_GAP),
                offset(MapScene.GAP),
            ),
        ),
    )
}

private fun layer(
    id: String,
    type: String,
    source: String = id,
    filter: JsonArray? = null,
    layout: JsonObject = obj(),
    paint: JsonObject = obj(),
): JsonObject {
    val all = obj("id" to id, "type" to type, "source" to source, "layout" to layout, "paint" to paint)
    return if (filter == null) all else JsonObject(all + ("filter" to filter))
}

private fun get(fact: String) = list("get", fact)

private fun obj(vararg parts: Pair<String, Any>) = JsonObject(parts.associate { (name, value) -> name to json(value) })

private fun list(vararg parts: Any) = JsonArray(parts.map(::json))

private fun json(value: Any): JsonElement = when (value) {
    is JsonElement -> value
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    else -> JsonNull
}
