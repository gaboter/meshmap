package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.math.tan

/** Проекция всех карт из плиток: весь мир это квадрат от 0 до 1, ноль на северо-западе. */
public object Mercator {
    private const val MAX_LAT = 85.0511

    public fun x(lon: Double): Double = (lon + 180) / 360

    public fun y(lat: Double): Double {
        val radians = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180
        return (1 - asinh(tan(radians)) / PI) / 2
    }

    public fun place(x: Double, y: Double): Place =
        Place(lat = atan(sinh(PI * (1 - 2 * y))) * 180 / PI, lon = x * 360 - 180)
}
