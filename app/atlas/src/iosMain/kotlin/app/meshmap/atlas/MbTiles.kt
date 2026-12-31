package app.meshmap.atlas

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.NativeSQLiteDriver
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileFile
import app.meshmap.geo.TileId
import okio.Path

/** Открывает MBTiles с готовыми картинками. Векторным нужен свой стиль, их не поддерживаем. */
public fun readMbTiles(file: Path): TileFile? = try {
    openToRead(file.toString()).use { it.describe(file.toString()) }
} catch (_: SQLiteException) {
    null
}

private fun openToRead(file: String): SQLiteConnection = NativeSQLiteDriver().open(file, OPEN_READONLY)

internal fun SQLiteConnection.describe(file: String): TileFile? {
    val facts = prepare("SELECT name, value FROM metadata").use { row ->
        buildMap { while (row.step()) if (!row.isNull(0) && !row.isNull(1)) put(row.getText(0), row.getText(1)) }
    }
    val zooms = one("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles") {
        if (isNull(0)) null else getLong(0).toInt() to getLong(1).toInt()
    }
    if (zooms == null || facts["format"] == "pbf") return null
    val corners = facts["bounds"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 4 }
    return TileFile(file, zooms.first, zooms.second, corners?.let { (west, south, east, north) -> Bounds(south, west, north, east) })
}

/** Строки в MBTiles считаются с юга, а у карты с севера. */
internal fun SQLiteConnection.picture(tile: TileId): ByteArray? = one(
    "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
    listOf(tile.zoom.toLong(), tile.x.toLong(), (1L shl tile.zoom) - 1 - tile.y),
) { if (isNull(0)) null else getBlob(0) }

/** Плитки из чужих MBTiles. Последние файлы держит открытыми: карта просит плитки десятками. */
internal class MbTilesPictures(private val open: (file: String) -> SQLiteConnection = ::openToRead) {
    private val opened = Locked(LinkedHashMap<String, SQLiteConnection>())

    /** Бросает [SQLiteException], если файла нет или он испорчен. */
    fun read(file: String, tile: TileId): ByteArray? = opened.use { all ->
        // Вынули и положили снова: так последний всегда в конце.
        val database = all.remove(file) ?: open(file)
        all[file] = database
        if (all.size > MAX_OPEN) all.remove(all.keys.first())?.close()
        database.picture(tile)
    }

    private companion object {
        const val MAX_OPEN = 4
    }
}

/** SQLITE_OPEN_READONLY */
private const val OPEN_READONLY = 1
