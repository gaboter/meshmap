package app.meshmap.atlas

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import androidx.compose.runtime.key
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileId
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Из чего складывается карта на сервере. */
internal enum class Layer(val path: String, val zooms: IntRange) {
    Map("osm", 0..14),
    Contours("contour-vector", 4..13),
    Satellite("satellite-raster", 0..12),
}

/** [savedAt]: когда область скачали целиком в последний раз. */
internal class StoredRegion(val id: Long, val name: String, val bounds: Bounds, val startedAt: Long, val savedAt: Long?, val bytes: Long) {
    val isReady: Boolean get() = savedAt != null && savedAt >= startedAt
}

/** Плитки карты на телефоне. Одна плитка хранится один раз, даже если нужна нескольким областям. */
internal class TileStore(context: Context) : SQLiteOpenHelper(context, "tiles.db", null, 1) {

    override fun onConfigure(database: SQLiteDatabase) {
        database.enableWriteAheadLogging()
    }

    override fun onCreate(database: SQLiteDatabase) {
        database.execSQL(
            """CREATE TABLE tiles (
                layer INTEGER NOT NULL, zoom INTEGER NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL,
                data BLOB NOT NULL, saved_at INTEGER NOT NULL, viewed INTEGER NOT NULL,
                PRIMARY KEY (layer, zoom, x, y)
            ) WITHOUT ROWID""",
        )
        database.execSQL(
            """CREATE TABLE regions (
                id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,
                south REAL NOT NULL, west REAL NOT NULL, north REAL NOT NULL, east REAL NOT NULL,
                started_at INTEGER NOT NULL, saved_at INTEGER, bytes INTEGER NOT NULL DEFAULT 0
            )""",
        )
    }

    override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    // --- Плитки

    fun read(layer: Layer, tile: TileId): ByteArray? =
        readableDatabase.rawQuery("SELECT data FROM tiles WHERE layer = ? AND zoom = ? AND x = ? AND y = ?", key(layer, tile)).use { row ->
            if (row.moveToFirst()) GZIPInputStream(row.getBlob(0).inputStream()).use { it.readBytes() } else null
        }

    /** [viewed]: плитку просто посмотрели. Нужную области плитку это не отбирает. */
    fun write(layer: Layer, tile: TileId, data: ByteArray, now: Long, viewed: Boolean): Int {
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(data) } }.toByteArray()
        writableDatabase.compileStatement("INSERT OR REPLACE INTO tiles VALUES (?, ?, ?, ?, ?, ?, ?)").use {
            it.bindTile(layer, tile)
            it.bindBlob(5, packed)
            it.bindLong(6, now)
            it.bindLong(7, if (viewed) 1 else 0)
            it.executeInsert()
        }
        return packed.size
    }

    /** Плитка уже есть и свежее [since]. Заодно закрепляет её за областью. */
    fun claim(layer: Layer, tile: TileId, since: Long): Int? {
        val size = readableDatabase.rawQuery(
            "SELECT LENGTH(data) FROM tiles WHERE layer = ? AND zoom = ? AND x = ? AND y = ? AND saved_at >= ?",
            key(layer, tile) + since.toString(),
        ).use { row -> if (row.moveToFirst()) row.getInt(0) else null } ?: return null
        writableDatabase.compileStatement("UPDATE tiles SET viewed = 0 WHERE layer = ? AND zoom = ? AND x = ? AND y = ? AND viewed = 1").use {
            it.bindTile(layer, tile)
            it.executeUpdateDelete()
        }
        return size
    }

    fun viewedBytes(): Long = number("SELECT COALESCE(SUM(LENGTH(data)), 0) FROM tiles WHERE viewed = 1")

    fun clearViewed() = writableDatabase.execSQL("DELETE FROM tiles WHERE viewed = 1")

    /** Убирает самые старые просмотренные плитки, пока они не поместятся в [limit]. */
    fun trimViewed(limit: Long) {
        var extra = viewedBytes() - limit
        while (extra > 0) {
            writableDatabase.execSQL(
                """DELETE FROM tiles WHERE (layer, zoom, x, y) IN
                    (SELECT layer, zoom, x, y FROM tiles WHERE viewed = 1 ORDER BY saved_at LIMIT 200)""",
            )
            val now = viewedBytes() - limit
            if (now >= extra) return
            extra = now
        }
    }

    // --- Области

    fun regions(): List<StoredRegion> = readableDatabase.rawQuery("SELECT * FROM regions ORDER BY id DESC", null).use { row ->
        buildList {
            while (row.moveToNext()) {
                val bounds = Bounds(row.getDouble(2), row.getDouble(3), row.getDouble(4), row.getDouble(5))
                add(StoredRegion(row.getLong(0), row.getString(1), bounds, row.getLong(6), if (row.isNull(7)) null else row.getLong(7), row.getLong(8)))
            }
        }
    }

    fun addRegion(name: String, bounds: Bounds, now: Long): Unit = writableDatabase.execSQL(
        "INSERT INTO regions (name, south, west, north, east, started_at) VALUES (?, ?, ?, ?, ?, ?)",
        arrayOf<Any>(name, bounds.south, bounds.west, bounds.north, bounds.east, now),
    )

    fun restartRegion(id: Long, now: Long): Unit =
        writableDatabase.execSQL("UPDATE regions SET started_at = ? WHERE id = ?", arrayOf(now, id))

    fun cancelRefresh(id: Long): Unit = writableDatabase.execSQL("UPDATE regions SET started_at = saved_at WHERE id = ?", arrayOf(id))

    fun finishRegion(id: Long, bytes: Long, now: Long): Unit =
        writableDatabase.execSQL("UPDATE regions SET saved_at = ?, bytes = ? WHERE id = ?", arrayOf(now, bytes, id))

    /** Удаляет область и плитки, которые не нужны другим областям. */
    fun deleteRegion(id: Long) {
        val all = regions()
        val region = all.find { it.id == id } ?: return
        val others = all.filter { it.id != id }
        val database = writableDatabase
        database.beginTransaction()
        try {
            for (layer in listOf(Layer.Map, Layer.Contours)) for (zoom in layer.zooms) {
                val kept = others.joinToString("") { " AND NOT (${it.bounds.condition(zoom)})" }
                database.execSQL(
                    "DELETE FROM tiles WHERE viewed = 0 AND layer = ${layer.ordinal} AND zoom = $zoom AND ${region.bounds.condition(zoom)}$kept",
                )
            }
            database.execSQL("DELETE FROM regions WHERE id = ?", arrayOf(id))
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    private fun Bounds.condition(zoom: Int): String {
        val first = tiles(zoom).first()
        val columns = tiles(zoom).takeWhile { it.y == first.y }.count()
        val rows = countTiles(zoom) / columns
        return "x BETWEEN ${first.x} AND ${first.x + columns - 1} AND y BETWEEN ${first.y} AND ${first.y + rows - 1}"
    }

    private fun number(query: String): Long = readableDatabase.compileStatement(query).use { it.simpleQueryForLong() }

    private fun key(layer: Layer, tile: TileId) = arrayOf(layer.ordinal, tile.zoom, tile.x, tile.y).map(Int::toString).toTypedArray()

    private fun SQLiteStatement.bindTile(layer: Layer, tile: TileId) =
        listOf(layer.ordinal, tile.zoom, tile.x, tile.y).forEachIndexed { index, value -> bindLong(index + 1, value.toLong()) }
}
