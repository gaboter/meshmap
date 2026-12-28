package app.meshmap.preferences

import kotlinx.serialization.Serializable

/**
 * Место кнопки карты: сколько до двух ближайших краёв экрана без выреза камеры. В точках экрана, поэтому размер
 * интерфейса его не сдвигает.
 */
@Serializable
public data class Spot(val x: Float, val y: Float, val fromRight: Boolean, val fromBottom: Boolean)

/** Места кнопок, которые игрок передвинул сам, по имени кнопки. Остальные стоят как обычно. */
@Serializable
public data class ButtonPlaces(val upright: Map<String, Spot> = emptyMap(), val sideways: Map<String, Spot> = emptyMap()) {
    public fun of(landscape: Boolean): Map<String, Spot> = if (landscape) sideways else upright

    public fun with(landscape: Boolean, spots: Map<String, Spot>): ButtonPlaces =
        if (landscape) copy(sideways = spots) else copy(upright = spots)
}
