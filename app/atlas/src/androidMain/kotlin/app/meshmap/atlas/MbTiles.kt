package app.meshmap.atlas

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileFile
import okio.Path

/** Открывает MBTiles с готовыми картинками. Векторным нужен свой стиль, их не поддерживаем. */
public fun readMbTiles(file: Path): TileFile? = try {
    SQLiteDatabase.openDatabase(file.toString(), null, SQLiteDatabase.OPEN_READONLY).use { database ->
        val facts = database.rawQuery("SELECT name, value FROM metadata", null).use { row ->
            buildMap { while (row.moveToNext()) put(row.getString(0), row.getString(1)) }
        }
        val zooms = database.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { row ->
            if (row.moveToFirst() && !row.isNull(0)) row.getInt(0) to row.getInt(1) else null
        }
        val corners = facts["bounds"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 4 }
        if (zooms == null || facts["format"] == "pbf") {
            null
        } else {
            TileFile(file.toString(), zooms.first, zooms.second, corners?.let { (west, south, east, north) -> Bounds(south, west, north, east) })
        }
    }
} catch (_: SQLiteException) {
    null
}
