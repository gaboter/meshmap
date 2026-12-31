package app.meshmap.atlas

import app.meshmap.geo.Bounds
import app.meshmap.geo.TileId
import okio.IOException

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
internal interface TileShelf {
    /**
     * [viewed]: плитку просто посмотрели. Нужную области плитку это не отбирает. Возвращает размер на диске.
     * Как и [claim], бросает [NoRoomForTiles].
     */
    fun write(layer: Layer, tile: TileId, data: ByteArray, now: Long, viewed: Boolean): Int

    /** Размер плитки, если она уже есть и свежее [since]. Заодно закрепляет её за областью. */
    fun claim(layer: Layer, tile: TileId, since: Long): Int?

    fun viewedBytes(): Long
    fun clearViewed()

    fun regions(): List<StoredRegion>
    fun addRegion(name: String, bounds: Bounds, now: Long)
    fun restartRegion(id: Long, now: Long)
    fun cancelRefresh(id: Long)
    fun finishRegion(id: Long, bytes: Long, now: Long)

    /** Удаляет область и плитки, которые не нужны другим областям. */
    fun deleteRegion(id: Long)
}

/** Сервер карты. */
internal interface TileServer {
    /** Сохранять ли то, что игрок просто посмотрел. */
    var saveViewed: Boolean

    /** Скачивает плитку для области. `null`: на этом месте пусто. Бросает [IOException] или [TileServerBusy]. */
    suspend fun download(layer: Layer, tile: TileId): ByteArray?

    /** Средний вес плитки там, где игрок уже смотрел карту. `null`, если он там почти не был. */
    fun averageSize(bounds: Bounds): Long?
}

/** То, что помнится между запусками. */
internal interface TileSettings {
    var saveViewed: Boolean
}

/** Место в телефоне кончилось. Это не [IOException]: повторять, как после обрыва связи, бесполезно. */
internal class NoRoomForTiles : RuntimeException()

/** Сервер просит зайти через [pauseSeconds]. */
internal class TileServerBusy(val pauseSeconds: Long) : IOException()
