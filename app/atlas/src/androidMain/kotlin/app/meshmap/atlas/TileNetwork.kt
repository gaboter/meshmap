package app.meshmap.atlas

import androidx.compose.runtime.remember
import app.meshmap.geo.Bounds
import app.meshmap.geo.Coverage
import app.meshmap.geo.TileId
import app.meshmap.geo.TileSource
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Cache
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Стоит между картой и интернетом: сначала ищет плитку в телефоне, потом на сервере. */
internal class TileNetwork(private val store: TileStore, cacheFolder: File) : Interceptor, Coverage {

    /** Сохранять ли то, что игрок просто посмотрел. */
    @Volatile
    var saveViewed = false

    private val loaded = ConcurrentHashMap.newKeySet<Pair<TileSource, TileId>>()
    private val sizes = ConcurrentHashMap<TileId, Int>()
    private var written = 0

    override val changes = MutableStateFlow(0)

    /** Временный запас нужен, чтобы не качать одно и то же, пока интернет есть. Без интернета он не помогает. */
    val client: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(cacheFolder, TEMPORARY_BYTES))
        .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .addInterceptor(this)
        .build()

    /** Для скачивания областей: без запаса и без ответов из телефона. */
    private val direct = client.newBuilder().cache(null).apply { interceptors().clear() }.build()

    override fun has(source: TileSource, tile: TileId): Boolean = (source to tile) in loaded

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder().header("User-Agent", USER_AGENT).build()
        val (layer, tile) = find(request.url) ?: return chain.proceed(request)
        store.read(layer, tile)?.let { data ->
            remember(layer, tile, on = true)
            return answer(request, data)
        }
        val response = try {
            chain.proceed(request)
        } catch (error: IOException) {
            remember(layer, tile, on = false)
            throw error
        }
        if (response.code != HTTP_OK) return response
        val body = response.body ?: return response
        val data = body.bytes()
        remember(layer, tile, on = true)
        if (layer == Layer.Map) sizes[tile] = data.size
        if (saveViewed) keep(layer, tile, data)
        return response.newBuilder().body(data.toResponseBody(body.contentType())).build()
    }

    /** Скачивает плитку для области. `null`: на этом месте пусто. */
    fun download(layer: Layer, tile: TileId): ByteArray? {
        val url = "$SERVER/${layer.path}/${tile.zoom}/${tile.x}/${tile.y}"
        direct.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { response ->
            return when (response.code) {
                HTTP_OK -> response.body?.bytes()
                HTTP_EMPTY, HTTP_NOT_FOUND -> null
                HTTP_TOO_MANY, HTTP_BUSY -> throw ServerBusy(response.header("Retry-After")?.toLongOrNull() ?: DEFAULT_PAUSE_S)
                else -> throw IOException("Сервер карты ответил ${response.code}")
            }
        }
    }

    /** Средний вес плитки там, где игрок уже смотрел карту. Сжатая плитка примерно вдвое легче. */
    fun averageSize(bounds: Bounds): Long? {
        val near = sizes.filterKeys { it.zoom == Layer.Map.zooms.last && it.bounds.center in bounds }.values
        return if (near.size < MIN_SAMPLE) null else near.sum() / near.size.toLong() / 2
    }

    private fun keep(layer: Layer, tile: TileId, data: ByteArray) {
        store.write(layer, tile, data, System.currentTimeMillis(), viewed = true)
        if (++written % TRIM_EVERY == 0) store.trimViewed(VIEWED_LIMIT)
    }

    private fun remember(layer: Layer, tile: TileId, on: Boolean) {
        val source = when (layer) {
            Layer.Map -> TileSource.Map
            Layer.Satellite -> TileSource.Satellite
            Layer.Contours -> return
        }
        val changed = if (on) loaded.add(source to tile) else loaded.remove(source to tile)
        if (changed) changes.update { it + 1 }
    }

    private fun find(url: HttpUrl): Pair<Layer, TileId>? {
        if (url.host != HOST || url.pathSegments.size != 5) return null
        val (_, name, zoom, x, y) = url.pathSegments
        val layer = Layer.entries.find { it.path == name } ?: return null
        return layer to TileId(zoom.toIntOrNull() ?: return null, x.toIntOrNull() ?: return null, y.toIntOrNull() ?: return null)
    }

    private fun answer(request: Request, data: ByteArray) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(HTTP_OK)
        .message("Из телефона")
        .body(data.toResponseBody("application/octet-stream".toMediaType()))
        .build()

    class ServerBusy(val pauseSeconds: Long) : IOException()

    private companion object {
        const val HOST = "tiles.versatiles.org"
        const val SERVER = "https://$HOST/tiles"
        const val USER_AGENT = "meshmap/0.1"
        const val TIMEOUT_S = 15L
        const val TEMPORARY_BYTES = 30L * 1024 * 1024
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
