package app.meshmap.atlas

import app.meshmap.geo.TileId
import platform.Foundation.NSString
import platform.Foundation.stringByRemovingPercentEncoding

internal const val TILE_HOST = "tiles.versatiles.org"

/** Что карта просит по этому адресу. */
internal sealed interface MapAddress {
    class Tile(val layer: Layer, val tile: TileId) : MapAddress

    /** Плитка из чужого MBTiles: `http://mbtiles.local/{zoom}/{x}/{y}?file=<путь>`. */
    class Picture(val file: String, val tile: TileId) : MapAddress

    /** Всё остальное: телефон сам на это не ответит. */
    data object Internet : MapAddress

    companion object {
        private const val PICTURE_HOST = "mbtiles.local"
        private const val FILE = "file="

        fun of(url: String): MapAddress {
            val path = url.substringAfter("://").substringBefore('?').split('/')
            return when (path.first()) {
                TILE_HOST -> tile(path)
                PICTURE_HOST -> picture(path, url.substringAfter('?', missingDelimiterValue = ""))
                else -> null
            } ?: Internet
        }

        private fun tile(path: List<String>): Tile? {
            val layer = Layer.entries.find { it.path == path.getOrNull(2) } ?: return null
            return if (path.size == 6) tileId(path)?.let { Tile(layer, it) } else null
        }

        private fun picture(path: List<String>, query: String): Picture? {
            val file = query.split('&').find { it.startsWith(FILE) }?.removePrefix(FILE)?.percentDecoded() ?: return null
            return if (path.size == 4) tileId(path)?.let { Picture(file, it) } else null
        }

        private fun tileId(path: List<String>): TileId? {
            val (zoom, x, y) = path.takeLast(3).map { it.toIntOrNull() ?: return null }
            return TileId(zoom, x, y)
        }

        @Suppress("CAST_NEVER_SUCCEEDS")
        private fun String.percentDecoded(): String? = (this as NSString).stringByRemovingPercentEncoding
    }
}
