package app.meshmap.map

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Grid
import app.meshmap.geo.TileSource

/** Самый низ: обычная карта, спутник или ничего, и сетка там, где карты нет. */
internal class GroundLayers(private val board: MapBoard, private val mapLayers: List<String>) {

    private var background: TileSource? = TileSource.Map
    private var grid: Grid? = null

    fun show(background: TileSource?, grid: Grid?) {
        if (background != this.background) {
            mapLayers.forEach { board.setVisible(it, background == TileSource.Map) }
            board.setVisible(Layers.SATELLITE, background == TileSource.Satellite)
            this.background = background
        }
        if (grid != this.grid) {
            board.setGeoJson(Layers.GAPS, collection(grid?.tiles.orEmpty().map { areaShape(it.bounds.corners()) }))
            board.setGeoJson(Layers.GRID, collection(grid?.lines.orEmpty().map { (from, to) -> lineShape(listOf(from, to)) }))
            this.grid = grid
        }
    }

    private fun Bounds.corners() = listOf(Place(north, west), Place(north, east), Place(south, east), Place(south, west))
}
