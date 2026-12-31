package app.meshmap.atlas

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileId
import okio.Buffer
import okio.GzipSink
import okio.GzipSource
import okio.Path
import okio.buffer
import okio.use

/**
 * База с плитками на iPhone. Таблицы и запросы те же, что у `TileStore` на Android.
 *
 * Одним соединением нельзя пользоваться сразу из двух потоков, поэтому у каждого своя очередь.
 * Читает карту отдельное: пока удаляется большая область, карта рисуется дальше.
 */
internal class SqliteTiles(driver: SQLiteDriver, file: Path) : TileShelf {
    // Открываются при первом обращении, а оно всегда не в главном потоке.
    private val writer by lazy { Locked(driver.open(file.toString()).apply { prepareTables() }) }
    private val reader by lazy {
        // Таблицы готовит пишущее.
        writer
        Locked(driver.open(file.toString()).apply { execSQL(WAIT) })
    }

    private fun SQLiteConnection.prepareTables() {
        execSQL(WAIT)
        execSQL("PRAGMA journal_mode = WAL")
        execSQL("PRAGMA synchronous = NORMAL")
        if (one("PRAGMA user_version") { getLong(0) } != 0L) return
        atomically {
            execSQL(
                """CREATE TABLE tiles (
                    layer INTEGER NOT NULL, zoom INTEGER NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL,
                    data BLOB NOT NULL, saved_at INTEGER NOT NULL, viewed INTEGER NOT NULL,
                    PRIMARY KEY (layer, zoom, x, y)
                ) WITHOUT ROWID""",
            )
            execSQL(
                """CREATE TABLE regions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,
                    south REAL NOT NULL, west REAL NOT NULL, north REAL NOT NULL, east REAL NOT NULL,
                    started_at INTEGER NOT NULL, saved_at INTEGER, bytes INTEGER NOT NULL DEFAULT 0
                )""",
            )
            execSQL("PRAGMA user_version = 1")
        }
    }

    // --- Плитки

    fun read(layer: Layer, tile: TileId): ByteArray? = reader.use { database ->
        database.one("SELECT data FROM tiles WHERE layer = ? AND zoom = ? AND x = ? AND y = ?", key(layer, tile)) { getBlob(0) }
    }?.let { packed -> GzipSource(Buffer().write(packed)).buffer().use { it.readByteArray() } }

    override fun write(layer: Layer, tile: TileId, data: ByteArray, now: Long, viewed: Boolean): Int {
        val packed = Buffer().also { out -> GzipSink(out).buffer().use { it.write(data) } }.readByteArray()
        change("INSERT OR REPLACE INTO tiles VALUES (?, ?, ?, ?, ?, ?, ?)", key(layer, tile) + listOf(packed, now, if (viewed) 1L else 0L))
        return packed.size
    }

    override fun claim(layer: Layer, tile: TileId, since: Long): Int? {
        val size = reader.use { database ->
            database.one(
                "SELECT LENGTH(data) FROM tiles WHERE layer = ? AND zoom = ? AND x = ? AND y = ? AND saved_at >= ?",
                key(layer, tile) + since,
            ) { getLong(0).toInt() }
        } ?: return null
        change("UPDATE tiles SET viewed = 0 WHERE layer = ? AND zoom = ? AND x = ? AND y = ? AND viewed = 1", key(layer, tile))
        return size
    }

    override fun viewedBytes(): Long = reader.use { database ->
        database.one("SELECT COALESCE(SUM(LENGTH(data)), 0) FROM tiles WHERE viewed = 1") { getLong(0) } ?: 0
    }

    override fun clearViewed(): Unit = change("DELETE FROM tiles WHERE viewed = 1")

    /** Убирает самые старые просмотренные плитки, пока они не поместятся в [limit]. */
    fun trimViewed(limit: Long) {
        var extra = viewedBytes() - limit
        while (extra > 0) {
            change(
                """DELETE FROM tiles WHERE (layer, zoom, x, y) IN
                    (SELECT layer, zoom, x, y FROM tiles WHERE viewed = 1 ORDER BY saved_at LIMIT 200)""",
            )
            val now = viewedBytes() - limit
            if (now >= extra) return
            extra = now
        }
    }

    // --- Области

    override fun regions(): List<StoredRegion> = reader.use { database ->
        database.prepare("SELECT * FROM regions ORDER BY id DESC").use { row ->
            buildList {
                while (row.step()) {
                    val bounds = Bounds(row.getDouble(2), row.getDouble(3), row.getDouble(4), row.getDouble(5))
                    add(StoredRegion(row.getLong(0), row.getText(1), bounds, row.getLong(6), if (row.isNull(7)) null else row.getLong(7), row.getLong(8)))
                }
            }
        }
    }

    override fun addRegion(name: String, bounds: Bounds, now: Long): Unit = change(
        "INSERT INTO regions (name, south, west, north, east, started_at) VALUES (?, ?, ?, ?, ?, ?)",
        listOf(name, bounds.south, bounds.west, bounds.north, bounds.east, now),
    )

    override fun restartRegion(id: Long, now: Long): Unit = change("UPDATE regions SET started_at = ? WHERE id = ?", listOf(now, id))

    override fun cancelRefresh(id: Long): Unit = change("UPDATE regions SET started_at = saved_at WHERE id = ?", listOf(id))

    override fun finishRegion(id: Long, bytes: Long, now: Long): Unit =
        change("UPDATE regions SET saved_at = ?, bytes = ? WHERE id = ?", listOf(now, bytes, id))

    override fun deleteRegion(id: Long) {
        val all = regions()
        val region = all.find { it.id == id } ?: return
        val others = all.filter { it.id != id }
        writer.use { database ->
            database.atomically {
                for (layer in listOf(Layer.Map, Layer.Contours)) for (zoom in layer.zooms) {
                    val kept = others.joinToString("") { " AND NOT (${it.bounds.condition(zoom)})" }
                    execSQL(
                        "DELETE FROM tiles WHERE viewed = 0 AND layer = ${layer.ordinal} AND zoom = $zoom AND ${region.bounds.condition(zoom)}$kept",
                    )
                }
                execute("DELETE FROM regions WHERE id = ?", listOf(id))
            }
        }
    }

    private fun Bounds.condition(zoom: Int): String {
        val first = tiles(zoom).first()
        val columns = tiles(zoom).takeWhile { it.y == first.y }.count()
        val rows = countTiles(zoom) / columns
        return "x BETWEEN ${first.x} AND ${first.x + columns - 1} AND y BETWEEN ${first.y} AND ${first.y + rows - 1}"
    }

    private fun key(layer: Layer, tile: TileId): List<Any> = listOf(layer.ordinal, tile.zoom, tile.x, tile.y).map(Int::toLong)

    private fun change(sql: String, values: List<Any> = emptyList()): Unit = writer.use { database ->
        try {
            database.execute(sql, values)
        } catch (error: SQLiteException) {
            // Другого способа узнать код ошибки библиотека не даёт.
            throw if (error.message.orEmpty().startsWith("Error code: $NO_ROOM,")) NoRoomForTiles() else error
        }
    }

    private companion object {
        /** Соединения иногда ждут друг друга, например при сбросе журнала в базу. */
        const val WAIT = "PRAGMA busy_timeout = 5000"

        /** SQLITE_FULL */
        const val NO_ROOM = 13
    }
}

/** Первая строка ответа или `null`, если ответ пуст. */
internal fun <T> SQLiteConnection.one(sql: String, values: List<Any> = emptyList(), read: SQLiteStatement.() -> T): T? =
    prepare(sql).use { statement ->
        statement.bind(values)
        if (statement.step()) statement.read() else null
    }

private fun SQLiteConnection.execute(sql: String, values: List<Any>): Unit = prepare(sql).use { statement ->
    statement.bind(values)
    statement.step()
}

private fun SQLiteConnection.atomically(action: SQLiteConnection.() -> Unit) {
    execSQL("BEGIN IMMEDIATE")
    try {
        action()
        execSQL("COMMIT")
    } catch (error: SQLiteException) {
        try {
            execSQL("ROLLBACK")
        } catch (_: SQLiteException) {
            // При нехватке места SQLite отменяет всё сама, отменять уже нечего.
        }
        throw error
    }
}

private fun SQLiteStatement.bind(values: List<Any>) = values.forEachIndexed { index, value ->
    when (value) {
        is Long -> bindLong(index + 1, value)
        is Double -> bindDouble(index + 1, value)
        is String -> bindText(index + 1, value)
        is ByteArray -> bindBlob(index + 1, value)
        else -> error("Такое в базу не кладём")
    }
}
