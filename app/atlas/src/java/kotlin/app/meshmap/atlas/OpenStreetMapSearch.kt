package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Поиск мест на сервере Nominatim. Его правила разрешают не больше одного запроса в секунду. */
public class OpenStreetMapSearch(private val server: String = "https://nominatim.openstreetmap.org") : PlaceSearch {

    @Serializable
    private data class Answer(
        val lat: String,
        val lon: String,
        val name: String? = null,
        @SerialName("display_name") val fullName: String,
        /** Юг, север, запад, восток. */
        @SerialName("boundingbox") val box: List<String>,
        val address: Map<String, String> = emptyMap(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val turn = Mutex()

    override suspend fun find(query: String): SearchResult {
        parseCoordinates(query)?.let { return SearchResult.Found(listOf(foundPoint(it, query.trim()))) }
        return turn.withLock {
            try {
                withContext(Dispatchers.IO) { ask(query.trim()) }
            } catch (_: IOException) {
                SearchResult.NoInternet
            } catch (_: IllegalArgumentException) {
                SearchResult.Failed
            } finally {
                delay(PAUSE_MS)
            }
        }
    }

    private fun ask(query: String): SearchResult {
        val address = "$server/search?format=jsonv2&addressdetails=1&limit=10&accept-language=ru&q=" + URLEncoder.encode(query, "UTF-8")
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return SearchResult.Failed
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            return SearchResult.Found(json.decodeFromString<List<Answer>>(text).map(::toPlace))
        } finally {
            connection.disconnect()
        }
    }

    private fun toPlace(answer: Answer): FoundPlace {
        val title = answer.name?.ifBlank { null } ?: answer.fullName.substringBefore(',')
        val area = listOf("state", "county", "country").firstNotNullOfOrNull { answer.address[it] }
        val (south, north, west, east) = answer.box.map(String::toDouble)
        return FoundPlace(
            title = title,
            note = area?.takeIf { it != title },
            place = Place(answer.lat.toDouble(), answer.lon.toDouble()),
            bounds = Bounds(south, west, north, east),
        )
    }

    private companion object {
        const val PAUSE_MS = 1_000L
        const val TIMEOUT_MS = 15_000
        const val USER_AGENT = "meshmap/0.1"
    }
}
