package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/** Сетка на местах, где карты нет. По ней видно расстояния и направление. */
public data class Grid(
    /** Сторона квадрата, метры. */
    val sideM: Int,
    val tiles: List<TileId>,
    val lines: List<Pair<Place, Place>>,
)

/** Сторона квадрата на экране не меньше этого, точек. */
private const val MIN_SIDE = 60.0
private const val METERS_PER_DEGREE = 111_320.0

/** Плитка на столько масштабов крупнее ещё годится вместо настоящей. */
private const val USEFUL_PARENTS = 4
private val SIDES = listOf(1, 2, 5).let { steps -> (1..5).flatMap { power -> steps.map { it * 10.0.pow(power).toInt() } } }

/** `null`, если карта есть везде, где видно. [source] `null`: фон выключен, сетка везде. */
public fun buildGrid(view: Viewport, source: TileSource?, coverage: Coverage): Grid? {
    val bounds = view.bounds
    val zoom = tileZoom(view.zoom, source ?: TileSource.Map)
    val empty = bounds.tiles(zoom).filter { source == null || !coverage.hasAnything(source, it) }.toList().ifEmpty { return null }
    val side = SIDES.firstOrNull { it / view.metersPerPixel >= MIN_SIDE * view.density } ?: return Grid(0, empty, emptyList())
    return Grid(side, empty, empty.flatMap { linesInside(it.bounds, bounds, side) })
}

/** Плитки с картинками карта берёт ближайшего масштаба, а рисованные всегда крупнее нужного. */
private fun tileZoom(zoom: Double, source: TileSource): Int =
    (if (source == TileSource.Satellite) zoom.roundToInt() else floor(zoom).toInt()).coerceIn(0, source.maxZoom)

private fun Coverage.hasAnything(source: TileSource, tile: TileId): Boolean =
    generateSequence(tile, TileId::parent).take(USEFUL_PARENTS + 1).any { has(source, it) }

/** Линии привязаны к земле, а не к экрану, поэтому при движении карты стоят на месте. */
private fun linesInside(tile: Bounds, screen: Bounds, side: Int): List<Pair<Place, Place>> {
    val south = maxOf(tile.south, screen.south)
    val north = minOf(tile.north, screen.north)
    val west = maxOf(tile.west, screen.west)
    val east = minOf(tile.east, screen.east)
    if (south >= north || west >= east) return emptyList()
    val stepLat = side / METERS_PER_DEGREE
    val stepLon = stepLat / cos(floor(screen.center.lat) * PI / 180)
    return multiples(stepLat, south, north).map { Place(it, west) to Place(it, east) } +
        multiples(stepLon, west, east).map { Place(south, it) to Place(north, it) }
}

private fun multiples(step: Double, from: Double, to: Double): List<Double> =
    (ceil(from / step).toLong()..floor(to / step).toLong()).map { it * step }
