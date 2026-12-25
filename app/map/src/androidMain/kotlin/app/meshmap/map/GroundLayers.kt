package app.meshmap.map

import androidx.compose.ui.graphics.toArgb
import app.meshmap.design.Palette
import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Grid
import app.meshmap.geo.TileSource
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Polygon

/** Самый низ: обычная карта, спутник или ничего, и сетка там, где карты нет. */
internal class GroundLayers(private val style: Style, colors: Palette) {

    private val mapLayers = style.layers.filter { it !is BackgroundLayer }
    private val gaps = GeoJsonSource(GAPS).also(style::addSource)
    private val lines = GeoJsonSource(LINES).also(style::addSource)
    private var background: TileSource? = TileSource.Map
    private var grid: Grid? = null

    init {
        val base = style.layers.first().id
        val tiles = TileSet("2.2.0", SATELLITE_URL).apply { maxZoom = TileSource.Satellite.maxZoom.toFloat() }
        style.addSource(RasterSource(SATELLITE, tiles, 512))
        // Каждый следующий слой встаёт сразу над основой, поэтому порядок обратный.
        style.addLayerAbove(RasterLayer(SATELLITE, SATELLITE).withProperties(visibility(Property.NONE)), base)
        style.addLayerAbove(LineLayer(LINES, LINES).withProperties(lineColor(colors.textMuted.copy(alpha = 0.35f).toArgb().toRgba()), lineWidth(1f)), base)
        style.addLayerAbove(FillLayer(GAPS, GAPS).withProperties(fillColor(colors.outside.toArgb().toRgba())), base)
    }

    fun show(background: TileSource?, grid: Grid?) {
        if (background != this.background) {
            mapLayers.forEach { it.setProperties(visible(background == TileSource.Map)) }
            style.getLayer(SATELLITE)?.setProperties(visible(background == TileSource.Satellite))
            this.background = background
        }
        if (grid != this.grid) {
            gaps.setGeoJson(collection(grid?.tiles.orEmpty().map { Feature.fromGeometry(it.bounds.toPolygon()) }))
            lines.setGeoJson(
                collection(
                    grid?.lines.orEmpty().map { (from, to) ->
                        Feature.fromGeometry(LineString.fromLngLats(listOf(from.toPoint(), to.toPoint())))
                    },
                ),
            )
            this.grid = grid
        }
    }

    private fun visible(on: Boolean) = visibility(if (on) Property.VISIBLE else Property.NONE)

    private fun Bounds.toPolygon(): Polygon {
        val corners = listOf(Place(north, west), Place(north, east), Place(south, east), Place(south, west), Place(north, west))
        return Polygon.fromLngLats(listOf(corners.map(Place::toPoint)))
    }

    private companion object {
        const val GAPS = "gaps"
        const val LINES = "grid"
        const val SATELLITE = "satellite"
        const val SATELLITE_URL = "https://tiles.versatiles.org/tiles/satellite-raster/{z}/{x}/{y}"
    }
}
