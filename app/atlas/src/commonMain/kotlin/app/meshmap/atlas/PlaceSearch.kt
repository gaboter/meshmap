package app.meshmap.atlas

import androidx.compose.runtime.Immutable
import app.meshmap.engine.Place
import app.meshmap.geo.Bounds

@Immutable
public data class FoundPlace(val title: String, val note: String?, val place: Place, val bounds: Bounds)

public sealed interface SearchResult {
    public data class Found(val places: List<FoundPlace>) : SearchResult
    public data object NoInternet : SearchResult

    /** Сервер ответил отказом. */
    public data object Failed : SearchResult
}

public interface PlaceSearch {
    /** Координаты разбирает сам телефон, остальное спрашивает у сервера OpenStreetMap. */
    public suspend fun find(query: String): SearchResult
}

/** Половина стороны области вокруг точки, градусы широты: примерно 5 км. */
private const val AROUND_POINT = 0.045

internal fun foundPoint(place: Place, title: String): FoundPlace = FoundPlace(
    title = title,
    note = null,
    place = place,
    bounds = Bounds(place.lat - AROUND_POINT, place.lon - AROUND_POINT * 2, place.lat + AROUND_POINT, place.lon + AROUND_POINT * 2),
)
