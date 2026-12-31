package app.meshmap.atlas

import androidx.sqlite.SQLiteException
import app.meshmap.geo.Bounds
import app.meshmap.geo.Coverage
import app.meshmap.geo.TileId
import app.meshmap.geo.TileSource
import app.meshmap.net.Http
import app.meshmap.net.HttpRequest
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.IOException
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLCache
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setValue

/** Стоит между картой и интернетом: сначала ищет плитку в телефоне, потом на сервере. */
internal class MapNetwork(
    private val store: SqliteTiles,
    private val http: Http,
    private val userAgent: String,
    private val scope: CoroutineScope,
    cacheFolder: NSURL,
) : MapRequests, Coverage, TileServer {

    /** Код 0: ответа нет. */
    private class Answer(val code: Int, val data: NSData?)

    private class Seen {
        val loaded = HashSet<Pair<TileSource, TileId>>()
        val sizes = HashMap<TileId, Int>()
    }

    @Volatile
    override var saveViewed = false

    private val seen = Locked(Seen())
    private val pictures = MbTilesPictures()

    @OptIn(ExperimentalAtomicApi::class)
    private val written = AtomicInt(0)

    override val changes = MutableStateFlow(0)

    /** Временный запас нужен, чтобы не качать одно и то же, пока интернет есть. Без интернета он не помогает. */
    private val session = NSURLSession.sessionWithConfiguration(
        NSURLSessionConfiguration.defaultSessionConfiguration.apply {
            URLCache = NSURLCache(memoryCapacity = 0u, diskCapacity = TEMPORARY_BYTES, directoryURL = cacheFolder)
            timeoutIntervalForRequest = TIMEOUT_S
            HTTPCookieStorage = null
        },
    )

    override fun has(source: TileSource, tile: TileId): Boolean = seen.use { (source to tile) in it.loaded }

    override fun load(url: String, onDone: (code: Int, data: NSData?) -> Unit): () -> Unit {
        val job = scope.launch(Dispatchers.IO) {
            val answer = try {
                answer(url)
            } catch (_: SQLiteException) {
                Answer(0, null)
            } catch (_: IOException) {
                Answer(0, null)
            }
            ensureActive()
            onDone(answer.code, answer.data)
        }
        return { job.cancel() }
    }

    private suspend fun answer(url: String): Answer = when (val address = MapAddress.of(url)) {
        is MapAddress.Tile -> tile(url, address.layer, address.tile)
        is MapAddress.Picture -> picture(address)
        MapAddress.Internet -> ask(url)
    }

    private fun picture(address: MapAddress.Picture): Answer {
        val data = try {
            pictures.read(address.file, address.tile)
        } catch (_: SQLiteException) {
            // Карту удалили, а нарисованное ещё не убрано.
            null
        }
        return if (data == null) Answer(HTTP_NOT_FOUND, null) else Answer(HTTP_OK, data.toNSData())
    }

    private suspend fun tile(url: String, layer: Layer, tile: TileId): Answer {
        store.read(layer, tile)?.let { data ->
            remember(layer, tile, on = true)
            return Answer(HTTP_OK, data.toNSData())
        }
        val answer = ask(url)
        if (answer.code == 0) remember(layer, tile, on = false)
        if (answer.code != HTTP_OK || answer.data == null) return answer
        remember(layer, tile, on = true)
        if (layer == Layer.Map) seen.use { it.sizes[tile] = answer.data.length.toInt() }
        if (saveViewed) keep(layer, tile, answer.data.toByteArray())
        return answer
    }

    private suspend fun ask(url: String): Answer = suspendCancellableCoroutine { waiting ->
        val address = NSURL.URLWithString(url)
        if (address == null) {
            waiting.resume(Answer(0, null))
            return@suspendCancellableCoroutine
        }
        val request = NSMutableURLRequest(uRL = address).apply { setValue(userAgent, forHTTPHeaderField = "User-Agent") }
        val task = session.dataTaskWithRequest(request) { data, response, error ->
            val code = if (error == null) (response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0 else 0
            waiting.resume(Answer(code, data))
        }
        waiting.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    override suspend fun download(layer: Layer, tile: TileId): ByteArray? {
        val url = "https://$TILE_HOST/tiles/${layer.path}/${tile.zoom}/${tile.x}/${tile.y}"
        return http.send(HttpRequest(url, mapOf("User-Agent" to userAgent))) { answer ->
            when (answer.code) {
                HTTP_OK -> answer.body.readByteArray()
                HTTP_EMPTY, HTTP_NOT_FOUND -> null
                HTTP_TOO_MANY, HTTP_BUSY -> throw TileServerBusy(answer.header("Retry-After")?.toLongOrNull() ?: DEFAULT_PAUSE_S)
                else -> throw IOException("Сервер карты ответил ${answer.code}")
            }
        }
    }

    /** Сжатая плитка примерно вдвое легче. */
    override fun averageSize(bounds: Bounds): Long? {
        val near = seen.use { seen -> seen.sizes.filterKeys { it.zoom == Layer.Map.zooms.last && it.bounds.center in bounds }.values }
        return if (near.size < MIN_SAMPLE) null else near.sum() / near.size.toLong() / 2
    }

    @OptIn(ExperimentalAtomicApi::class)
    private fun keep(layer: Layer, tile: TileId, data: ByteArray) {
        try {
            store.write(layer, tile, data, Clock.System.now().toEpochMilliseconds(), viewed = true)
            if (written.incrementAndFetch() % TRIM_EVERY == 0) store.trimViewed(VIEWED_LIMIT)
        } catch (_: NoRoomForTiles) {
            // Плитка уже скачана, показать её можно и без записи.
        }
    }

    private fun remember(layer: Layer, tile: TileId, on: Boolean) {
        val source = when (layer) {
            Layer.Map -> TileSource.Map
            Layer.Satellite -> TileSource.Satellite
            Layer.Contours -> return
        }
        val changed = seen.use { if (on) it.loaded.add(source to tile) else it.loaded.remove(source to tile) }
        if (changed) changes.update { it + 1 }
    }

    private companion object {
        const val TIMEOUT_S = 15.0
        const val TEMPORARY_BYTES = 31_457_280uL
        const val VIEWED_LIMIT = 500L * 1024 * 1024
        const val TRIM_EVERY = 200
        const val MIN_SAMPLE = 3
        const val DEFAULT_PAUSE_S = 30L

        const val HTTP_OK = 200
        const val HTTP_EMPTY = 204
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY = 429
        const val HTTP_BUSY = 503
    }
}
