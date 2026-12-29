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
public fun turnBetween(from: Double, to: Double): Double = abs(turn(from, to))

/** Кратчайший поворот от одного направления к другому, от −180 до 180. По часовой со знаком плюс. */
public fun turn(from: Double, to: Double): Double = (to - from + 180).mod(360.0) - 180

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
 * Куда человек идёт, по пути, который он только что прошёл. Куда он смотрит, знает [Gaze].
 *
 * Как повёрнут телефон, неважно: он может лежать в кармане вверх ногами. Курс, который считает сам
 * приёмник, тоже не годится: на скорости шага он расходится с настоящим путём на десятки градусов.
 * Кто остановился, тот сохраняет курс, с которым пришёл.
 */
public class Course {

    /** Последние шаги, новые в конце. У стоящего одно место, от него и считаем, ушёл ли он. */
    private val path = ArrayDeque<Place>()

    /** Градусы от севера. `null`, пока человек никуда не шёл. */
    public var degrees: Double? = null
        private set

    /** [accuracy]: погрешность места, метры. [walking]: приёмник уверен, что человек идёт, а не стоит. */
    public fun moved(to: Place, accuracy: Double, walking: Boolean): Double? {
        // У стоящего место дрожит в пределах погрешности, и меньший сдвиг ещё не шаги.
        val reach = if (walking) STRETCH_M else max(STRETCH_M, accuracy)
        if (!walking) path.keepLast(1)
        val start = path.indexOfLast { it.metersTo(to) >= reach }
        if (start >= 0) {
            degrees = path[start].bearingTo(to)
            path.keepLast(if (walking) path.size - start else 0)
        }
        if (walking || path.isEmpty()) path += to
        path.keepLast(MAX_STEPS)
        return degrees
    }

    private fun ArrayDeque<Place>.keepLast(count: Int) {
        while (size > count) removeFirst()
    }

    /** Для таких расстояний Земля плоская. */
    private fun Place.metersTo(other: Place): Double =
        hypot(other.lat - lat, (other.lon - lon) * cos(lat * PI / 180)) * METERS_IN_DEGREE

    private companion object {
        /** Курс считаем по стольким последним метрам. */
        const val STRETCH_M = 10.0

        /** Кто топчется на пятачке, за минуту далеко не уйдёт, и помнить больше незачем. */
        const val MAX_STEPS = 60
    }
}
