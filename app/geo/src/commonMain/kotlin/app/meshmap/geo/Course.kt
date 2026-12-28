package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Направление отсюда на другую точку, градусы от севера. */
public fun Place.bearingTo(other: Place): Double {
    val east = Mercator.x(other.lon) - Mercator.x(lon)
    val north = Mercator.y(lat) - Mercator.y(other.lat)
    return if (east == 0.0 && north == 0.0) 0.0 else (atan2(east, north) * 180 / PI).mod(360.0)
}

/** На сколько градусов отличаются два направления, от 0 до 180. */
public fun turnBetween(from: Double, to: Double): Double = abs((to - from + 180).mod(360.0) - 180)

/** Место в [meters] метрах отсюда по направлению [bearing]. Для расстояний до нескольких километров. */
public fun Place.shifted(bearing: Double, meters: Double): Place {
    val angle = bearing * PI / 180
    return Place(
        lat = lat + meters * cos(angle) / METERS_IN_DEGREE,
        lon = lon + meters * sin(angle) / (METERS_IN_DEGREE * cos(lat * PI / 180)),
    )
}

private const val METERS_IN_DEGREE = 111_195.0

/**
 * Куда человек идёт, по его последним шагам.
 *
 * Как повёрнут телефон, неважно: он может лежать в кармане вверх ногами. Кто остановился,
 * тот сохраняет курс, с которым пришёл.
 */
public class Course {

    /** Отсюда считаем пройденное с тех пор, как курс определили в последний раз. */
    private var from: Place? = null

    /** Градусы от севера. `null`, пока человек никуда не шёл. */
    public var degrees: Double? = null
        private set

    /**
     * [accuracy]: погрешность места, метры. [satelliteCourse]: курс, который посчитал сам
     * приёмник, есть только на ходу.
     */
    public fun moved(to: Place, accuracy: Double, satelliteCourse: Double?): Double? {
        val start = from
        when {
            satelliteCourse != null -> turn(satelliteCourse, to)
            start == null -> from = to
            // Меньший сдвиг может оказаться не шагами, а дрожанием места.
            start.metersTo(to) >= max(MIN_STEP_M, accuracy) -> turn(start.bearingTo(to), to)
        }
        return degrees
    }

    private fun turn(course: Double, at: Place) {
        degrees = course
        from = at
    }

    /** Для таких расстояний Земля плоская. */
    private fun Place.metersTo(other: Place): Double =
        hypot(other.lat - lat, (other.lon - lon) * cos(lat * PI / 180)) * METERS_IN_DEGREE

    private companion object {
        const val MIN_STEP_M = 10.0
    }
}
