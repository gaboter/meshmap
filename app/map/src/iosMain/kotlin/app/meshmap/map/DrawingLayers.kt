package app.meshmap.map

import androidx.compose.ui.graphics.toArgb
import app.meshmap.design.Palette
import app.meshmap.files.loadPicture
import app.meshmap.geo.Drawing
import app.meshmap.geo.TileFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSCharacterSet
import platform.Foundation.NSString
import platform.Foundation.stringByAddingPercentEncodingWithAllowedCharacters

/** Свои карты игрока: картинки на земле, точки, линии и зоны. [isCurrent]: стиль, в который они добавлены, ещё на карте. */
internal class DrawingLayers(
    private val board: MapBoard,
    colors: Palette,
    private val below: String,
    private val isCurrent: () -> Boolean,
) {

    private class Shown(var opacity: Float) {
        val layers = mutableListOf<String>()
        val sources = mutableListOf<String>()

        /** Все картинки прочитаны. */
        var complete = false
    }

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
            target.layers.forEach { board.setOpacity(it, opacity.toDouble()) }
        }
    }

    private fun opacityOf(drawing: Drawing) = opacities[drawing] ?: 1f

    suspend fun show(all: List<Drawing>) {
        // Карты лежат стопкой, поэтому после изменения порядка их надо положить заново.
        val kept = shown.entries.zip(all).takeWhile { (old, new) -> old.key == new && old.value.complete }.size
        shown.keys.drop(kept).forEach { remove(checkNotNull(shown.remove(it))) }
        all.drop(kept).forEach { drawing -> add(drawing, shown.getOrPut(drawing) { Shown(opacityOf(drawing)) }) }
    }

    private suspend fun add(drawing: Drawing, target: Shown) {
        drawing.tiles?.let { file ->
            target.add(
                { board.addTiles(it, file.url, file.minZoom, file.maxZoom) },
                { layer, source -> board.addRaster(layer, source, below, fades = true) },
            )
        }
        for (image in drawing.images) {
            val picture = withContext(Dispatchers.Default) { loadPicture(image.file, MAX_IMAGE_SIDE)?.toUIImage(density = 1f) } ?: continue
            // Пока картинка читалась, могли сменить тему, а с ней и стиль.
            if (!isCurrent()) return
            target.add(
                { board.addPicture(it, picture, image.corners) },
                { layer, source -> board.addRaster(layer, source, below, fades = false) },
            )
        }
        target.addShapes(
            drawing.areas.map {
                areaShape(it.edge, Facts.FILL to it.fill.toInt().toRgba(), Facts.COLOR to it.line.toInt().toRgba(), Facts.WIDTH to AREA_LINE)
            },
            { layer, source -> board.addFill(layer, source, below) },
            { layer, source -> board.addLine(layer, source, below, round = false) },
        )
        target.addShapes(
            drawing.strokes.filter { it.places.size > 1 }.map { lineShape(it.places, Facts.COLOR to it.color.toInt().toRgba(), Facts.WIDTH to it.width) },
            { layer, source -> board.addLine(layer, source, below, round = true) },
        )
        target.addShapes(
            drawing.pins.map { pointShape(it.place, Facts.TITLE to it.title, Facts.COLOR to pin, Facts.HALO to halo) },
            { layer, source -> board.addDot(layer, source, below) },
            { layer, source -> board.addTitle(layer, source, below) },
        )
        target.complete = true
    }

    private fun Shown.addShapes(shapes: List<Shape>, vararg above: (layer: String, source: String) -> Unit) {
        if (shapes.isEmpty()) return
        add({ board.addShapes(it); board.setGeoJson(it, collection(shapes)) }, *above)
    }

    private fun Shown.add(addSource: (String) -> Unit, vararg above: (layer: String, source: String) -> Unit) {
        val source = nextId()
        addSource(source)
        sources += source
        above.forEach { addLayer ->
            val layer = nextId()
            addLayer(layer, source)
            board.setOpacity(layer, opacity.toDouble())
            layers += layer
        }
    }

    private fun remove(old: Shown) {
        old.layers.forEach(board::removeLayer)
        old.sources.forEach(board::removeSource)
    }

    private fun nextId() = "drawing-${lastId++}"

    private companion object {
        /** Больше не покажет видеочип старого телефона. */
        const val MAX_IMAGE_SIDE = 4096
        const val AREA_LINE = 2
    }
}

/** Плитки из файла отдаёт сам MapRequests: он узнаёт их по этому адресу. */
@Suppress("CAST_NEVER_SUCCEEDS")
private val TileFile.url: String
    get() {
        val path = (file as NSString).stringByAddingPercentEncodingWithAllowedCharacters(NSCharacterSet.alphanumericCharacterSet)
        return "http://mbtiles.local/{z}/{x}/{y}?file=$path"
    }
