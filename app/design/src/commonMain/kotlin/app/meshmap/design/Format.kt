package app.meshmap.design

import app.meshmap.engine.Place
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_M = 6_371_008.8
private const val RADIANS = PI / 180

/** Расстояние по поверхности земли, метры. */
public fun Place.distanceTo(other: Place): Double {
    val dLat = sin((other.lat - lat) * RADIANS / 2)
    val dLon = sin((other.lon - lon) * RADIANS / 2)
    val h = dLat * dLat + cos(lat * RADIANS) * cos(other.lat * RADIANS) * dLon * dLon
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceAtMost(1.0)))
}

public fun formatDistance(meters: Double): String = when {
    meters < 1_000 -> "${meters.roundToInt()} м"
    meters < 10_000 -> "${(meters / 100).roundToInt().let { "${it / 10},${it % 10}" }} км"
    else -> "${(meters / 1_000).roundToInt()} км"
}

/** «8 с назад», «11 мин назад», «3 ч назад», «2 дня назад». */
public fun formatAge(ageMs: Long): String {
    val seconds = (ageMs / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "$seconds с назад"
        seconds < 3_600 -> "${seconds / 60} мин назад"
        seconds < 86_400 -> "${seconds / 3_600} ч назад"
        else -> "${plural(seconds / 86_400, "день", "дня", "дней")} назад"
    }
}

/** Число с существительным в нужной форме: 1 час, 2 часа, 5 часов. */
public fun plural(count: Long, one: String, few: String, many: String): String {
    val form = when {
        count % 100 in 11..14 -> many
        count % 10 == 1L -> one
        count % 10 in 2..4 -> few
        else -> many
    }
    return "$count $form"
}

/** Длина пути: до километра в метрах, дальше с десятыми. */
public fun formatLength(meters: Double): String =
    if (meters < 1_000) "${meters.roundToInt()} м" else "${decimal(meters / 1_000)} км"

public fun formatSize(bytes: Long): String {
    val megabytes = bytes / 1_048_576.0
    return when {
        megabytes < 1 -> "${(bytes + 1_023) / 1_024} КБ"
        megabytes < 10 -> "${decimal(megabytes)} МБ"
        else -> "${megabytes.roundToInt()} МБ"
    }
}

/** «12 из 30 МБ», а если единицы разные, «800 КБ из 30 МБ». */
public fun formatProgress(loaded: Long, total: Long): String {
    val (ready, readyUnit) = formatSize(loaded).split(' ')
    val (all, unit) = formatSize(total).split(' ')
    return if (readyUnit == unit) "$ready из $all $unit" else "$ready $readyUnit из $all $unit"
}

/** «3 ч 10 мин», «4 мин», «20 с». */
public fun formatDuration(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "${ms / 1_000} с"
        minutes < 60 -> "$minutes мин"
        else -> "${minutes / 60} ч ${twoDigits(minutes % 60)} мин"
    }
}

/** «20.12.2026» */
public fun formatDate(unixMs: Long): String = localTime(unixMs).run { "${twoDigits(day)}.${twoDigits(month)}.$year" }

/** «24 декабря» */
public fun formatDay(unixMs: Long): String = localTime(unixMs).run { "$day ${MONTHS[month - 1]}" }

/** «24 декабря, 14:05» */
public fun formatMoment(unixMs: Long): String = "${formatDay(unixMs)}, ${formatTime(unixMs)}"

/** «14:05» */
public fun formatTime(unixMs: Long): String = localTime(unixMs).run { "${twoDigits(hour)}:${twoDigits(minute)}" }

/** Время на часах телефона. Месяцы и дни считаются с единицы. */
internal class LocalTime(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int)

internal expect fun localTime(unixMs: Long): LocalTime

private val MONTHS = listOf(
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря",
)

private fun twoDigits(value: Number) = value.toString().padStart(2, '0')

/** Одна цифра после запятой. Ноль не пишем. */
private fun decimal(value: Double): String {
    val tenths = (value * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10},${tenths % 10}"
}
