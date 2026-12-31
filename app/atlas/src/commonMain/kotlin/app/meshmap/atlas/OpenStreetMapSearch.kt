package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.net.Http
import app.meshmap.net.HttpRequest
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.IOException

/** Поиск мест на сервере Nominatim. Его правила разрешают не больше одного запроса в секунду. */
public class OpenStreetMapSearch(
    private val http: Http,
    private val version: String,
    private val server: String = "https://nominatim.openstreetmap.org",
) : PlaceSearch {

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
                ask(query.trim())
            } catch (_: IOException) {
                SearchResult.NoInternet
            } catch (_: IllegalArgumentException) {
                SearchResult.Failed
            } finally {
                // Отменённый запрос сервер тоже посчитал.
                withContext(NonCancellable) { delay(PAUSE_MS) }
            }
        }
    }

    private suspend fun ask(query: String): SearchResult {
        val address = "$server/search?format=jsonv2&addressdetails=1&limit=10&accept-language=ru&q=" + query.percentEncoded()
        return http.send(HttpRequest(address, mapOf("User-Agent" to "meshmap/$version"))) { answer ->
            if (answer.code != HTTP_OK) return@send SearchResult.Failed
            SearchResult.Found(json.decodeFromString<List<Answer>>(answer.body.readUtf8()).map(::toPlace))
        }
    }

    private fun String.percentEncoded() = encodeToByteArray().joinToString("") { byte ->
        val char = byte.toInt().toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-_.") {
            char.toString()
        } else {
            "%" + byte.toUByte().toString(16).uppercase().padStart(2, '0')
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
        const val HTTP_OK = 200
    }
}
