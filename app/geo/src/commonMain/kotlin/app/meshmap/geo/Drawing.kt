package app.meshmap.geo

import app.meshmap.engine.Place
import kotlinx.serialization.Serializable

/** Всё, что своя карта рисует поверх обычной. */
@Serializable
public data class Drawing(
    val images: List<GroundImage> = emptyList(),
    val pins: List<Pin> = emptyList(),
    val strokes: List<Polyline> = emptyList(),
    val areas: List<Area> = emptyList(),
    /** Файл с готовыми плитками-картинками. */
    val tiles: TileFile? = null,
) {
    public val isEmpty: Boolean
        get() = images.isEmpty() && pins.isEmpty() && strokes.isEmpty() && areas.isEmpty() && tiles == null

    public val bounds: Bounds?
        get() = Bounds.of(
            images.flatMap { it.corners } + pins.map { it.place } + strokes.flatMap { it.places } + areas.flatMap { it.edge } +
                listOfNotNull(tiles?.bounds).flatMap { listOf(Place(it.south, it.west), Place(it.north, it.east)) },
        )
}

/** Картинка на земле. Углы по часовой стрелке от левого верхнего. */
@Serializable
public data class GroundImage(val file: String, val corners: List<Place>)

@Serializable
public data class Pin(val place: Place, val title: String)

/** Цвет в виде 0xAARRGGBB. */
@Serializable
public data class Polyline(val places: List<Place>, val color: Long, val width: Float)

@Serializable
public data class Area(val edge: List<Place>, val fill: Long, val line: Long)

@Serializable
public data class TileFile(val file: String, val minZoom: Int, val maxZoom: Int, val bounds: Bounds?)
