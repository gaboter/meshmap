package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.math.floor
import kotlinx.serialization.Serializable

/** Прямоугольник по сторонам света. */
@Serializable
public data class Bounds(val south: Double, val west: Double, val north: Double, val east: Double) {
    public val center: Place get() = Place((south + north) / 2, (west + east) / 2)

    public operator fun contains(place: Place): Boolean = place.lat in south..north && place.lon in west..east

    /** Плитки, которые закрывают эту область. */
    public fun tiles(zoom: Int): Sequence<TileId> = sequence {
        val columns = range(Mercator.x(west), Mercator.x(east), zoom)
        val rows = range(Mercator.y(north), Mercator.y(south), zoom)
        for (y in rows) for (x in columns) yield(TileId(zoom, x, y))
    }

    public fun countTiles(zoom: Int): Long {
        val columns = range(Mercator.x(west), Mercator.x(east), zoom)
        val rows = range(Mercator.y(north), Mercator.y(south), zoom)
        return (columns.last - columns.first + 1L) * (rows.last - rows.first + 1L)
    }

    private fun range(from: Double, to: Double, zoom: Int): IntRange {
        val side = 1 shl zoom
        return floor(from * side).toInt().coerceIn(0, side - 1)..floor(to * side).toInt().coerceIn(0, side - 1)
    }

    public companion object {
        public fun of(places: Iterable<Place>): Bounds? {
            val all = places.toList().ifEmpty { return null }
            return Bounds(all.minOf { it.lat }, all.minOf { it.lon }, all.maxOf { it.lat }, all.maxOf { it.lon })
        }
    }
}

/** Плитка карты. */
@Serializable
public data class TileId(val zoom: Int, val x: Int, val y: Int) {
    public val parent: TileId? get() = if (zoom == 0) null else TileId(zoom - 1, x / 2, y / 2)

    public val bounds: Bounds
        get() {
            val side = (1 shl zoom).toDouble()
            val northWest = Mercator.place(x / side, y / side)
            val southEast = Mercator.place((x + 1) / side, (y + 1) / side)
            return Bounds(southEast.lat, northWest.lon, northWest.lat, southEast.lon)
        }
}
