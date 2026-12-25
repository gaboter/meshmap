package app.meshmap.map

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import app.meshmap.design.Palette
import app.meshmap.design.title
import app.meshmap.engine.Place
import app.meshmap.files.loadPicture
import app.meshmap.geo.Area
import app.meshmap.geo.Drawing
import app.meshmap.geo.Pin
import app.meshmap.geo.Polyline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.Source
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Polygon

/** Свои карты игрока: картинки на земле, точки, линии и зоны. */
internal class DrawingLayers(private val style: Style, colors: Palette, private val below: String) {

    private class Shown(var opacity: Float, val layers: MutableList<Layer> = mutableListOf(), val sources: MutableList<Source> = mutableListOf())

    private val pin = colors.text.toArgb().toRgba()
    private val halo = colors.outline.toArgb().toRgba()
    private val shown = linkedMapOf<Drawing, Shown>()
    private var opacities = emptyMap<Drawing, Float>()
    private var lastId = 0

    fun fade(next: Map<Drawing, Float>) {
        opacities = next
        shown.forEach { (drawing, target) ->
            val opacity = opacityOf(drawing)
            if (opacity == target.opacity) return@forEach
            target.opacity = opacity
            target.layers.forEach { it.fade(opacity) }
        }
    }

    private fun opacityOf(drawing: Drawing) = opacities[drawing] ?: 1f

    suspend fun show(all: List<Drawing>) {
        // Карты лежат стопкой, поэтому после изменения порядка их надо положить заново.
        val kept = shown.keys.zip(all).takeWhile { (old, new) -> old == new }.size
        shown.keys.drop(kept).forEach { remove(checkNotNull(shown.remove(it))) }
        all.drop(kept).forEach { drawing -> add(drawing, shown.getOrPut(drawing) { Shown(opacityOf(drawing)) }) }
    }

    private suspend fun add(drawing: Drawing, target: Shown) {
        drawing.tiles?.let { file ->
            val id = nextId()
            target.add(RasterSource(id, "mbtiles://${file.file}", 256), RasterLayer(id, id))
        }
        for (image in drawing.images) {
            val picture = withContext(Dispatchers.Default) { loadPicture(image.file, MAX_IMAGE_SIDE) } ?: continue
            // Пока картинка читалась, могли сменить тему, а с ней и стиль.
            if (!style.isFullyLoaded) return
            val (topLeft, topRight, bottomRight, bottomLeft) = image.corners.map(Place::toLatLng)
            val id = nextId()
            target.add(
                ImageSource(id, LatLngQuad(topLeft, topRight, bottomRight, bottomLeft), picture.asAndroidBitmap()),
                RasterLayer(id, id).withProperties(rasterFadeDuration(0f)),
            )
        }
        target.addShapes(drawing.areas.map(::areaFeature)) {
            listOf(
                FillLayer(nextId(), it).withProperties(fillColor(get(FILL))),
                LineLayer(nextId(), it).withProperties(lineColor(get(COLOR)), lineWidth(2f)),
            )
        }
        target.addShapes(drawing.strokes.map(::strokeFeature)) {
            listOf(
                LineLayer(nextId(), it).withProperties(
                    lineColor(get(COLOR)),
                    lineWidth(get(WIDTH)),
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                ),
            )
        }
        target.addShapes(drawing.pins.map(::pinFeature)) {
            listOf(
                CircleLayer(nextId(), it).withProperties(
                    circleRadius(5f), circleColor(pin), circleStrokeColor(halo), circleStrokeWidth(2f),
                ),
                SymbolLayer(nextId(), it).withProperties(
                    textField(get(TITLE)),
                    textFont(arrayOf("fira_sans_condensed_regular")),
                    textSize(14f),
                    textColor(pin),
                    textHaloColor(halo),
                    textHaloWidth(1.5f),
                    textAnchor(Property.TEXT_ANCHOR_LEFT),
                    textOffset(arrayOf(0.7f, 0f)),
                ),
            )
        }
    }

    private fun Shown.addShapes(features: List<Feature>, layers: (source: String) -> List<Layer>) {
        if (features.isEmpty()) return
        val id = nextId()
        add(GeoJsonSource(id, collection(features)), *layers(id).toTypedArray())
    }

    private fun Shown.add(source: Source, vararg above: Layer) {
        style.addSource(source)
        sources += source
        above.forEach {
            it.fade(opacity)
            style.addLayerBelow(it, below)
        }
        layers += above
    }

    private fun Layer.fade(opacity: Float) = when (this) {
        is RasterLayer -> setProperties(rasterOpacity(opacity))
        is FillLayer -> setProperties(fillOpacity(opacity))
        is LineLayer -> setProperties(lineOpacity(opacity))
        is CircleLayer -> setProperties(circleOpacity(opacity), circleStrokeOpacity(opacity))
        is SymbolLayer -> setProperties(textOpacity(opacity))
        else -> Unit
    }

    private fun remove(old: Shown) {
        old.layers.forEach(style::removeLayer)
        old.sources.forEach(style::removeSource)
    }

    private fun nextId() = "drawing-${lastId++}"

    private fun areaFeature(area: Area) =
        Feature.fromGeometry(Polygon.fromLngLats(listOf((area.edge + area.edge.first()).map(Place::toPoint)))).apply {
            addStringProperty(FILL, area.fill.toInt().toRgba())
            addStringProperty(COLOR, area.line.toInt().toRgba())
        }

    private fun strokeFeature(stroke: Polyline) =
        Feature.fromGeometry(LineString.fromLngLats(stroke.places.map(Place::toPoint))).apply {
            addStringProperty(COLOR, stroke.color.toInt().toRgba())
            addNumberProperty(WIDTH, stroke.width)
        }

    private fun pinFeature(pin: Pin) = Feature.fromGeometry(pin.place.toPoint()).apply { addStringProperty(TITLE, pin.title) }

    private companion object {
        const val FILL = "fill"
        const val COLOR = "color"
        const val WIDTH = "width"
        const val TITLE = "title"

        /** Больше не покажет видеочип старого телефона. */
        const val MAX_IMAGE_SIDE = 4096
    }
}
