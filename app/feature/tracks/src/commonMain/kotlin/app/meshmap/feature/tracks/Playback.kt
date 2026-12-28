package app.meshmap.feature.tracks

import androidx.compose.ui.graphics.Color
import app.meshmap.engine.Place
import app.meshmap.engine.Track
import app.meshmap.engine.TrackPoint
import app.meshmap.engine.Vitals
import app.meshmap.geo.Bounds
import app.meshmap.geo.bearingTo
import app.meshmap.map.MapTrail
import app.meshmap.map.MapUnit

/** Точки чаще не нужны: столько на экране всё равно не различить. */
private const val MAX_POINTS = 2_000

/** Кусок пути или времени, на протяжении которого состояние одно. */
internal class Stretch(val vitals: Vitals, val from: Long, val to: Long)

/** Записанный путь, по которому можно ходить во времени. */
internal class Playback(track: Track) {
    private val looks = track.looks.associateBy { it.id }

    /** Смену состояния не пропускаем, даже если точек слишком много: по ней красится путь. */
    private val points = track.points.let { all ->
        all.filterIndexed { index, point ->
            index % (all.size / MAX_POINTS + 1) == 0 || index == all.lastIndex || point.vitals != all[index - 1].vitals
        }
    }

    val start: Long = points.first().at
    val end: Long = points.last().at
    val bounds: Bounds = checkNotNull(Bounds.of(points.map { it.place }))

    /** Для шкалы времени. */
    val stretches: List<Stretch> = runs().map { run -> Stretch(look(run.first()), run.first().at, run.last().at) }

    /** Где я был в этот момент, в каком состоянии и куда шёл. */
    fun at(time: Long): MapUnit {
        val index = lastBefore(time)
        val from = points[index]
        val to = points.getOrNull(index + 1) ?: from
        val share = if (to.at > from.at) ((time - from.at).toDouble() / (to.at - from.at)).coerceIn(0.0, 1.0) else 0.0
        val place = Place(from.place.lat + (to.place.lat - from.place.lat) * share, from.place.lon + (to.place.lon - from.place.lon) * share)
        val towards = if (to != from) from.place to to.place else (points.getOrNull(index - 1) ?: from).place to from.place
        return MapUnit(id = 0, place, towards.first.bearingTo(towards.second), vitals = look(from), isMe = true)
    }

    /** Пройденное ярко, остальное бледно. */
    fun trails(time: Long, color: (Vitals) -> Color): List<MapTrail> {
        val split = lastBefore(time)
        val now = points[split].copy(place = at(time).place)
        val passed = runs(points.take(split + 1) + now).map { MapTrail(color(look(it.first())), listOf(it.places())) }
        val ahead = runs(listOf(now) + points.drop(split + 1)).map { MapTrail(color(look(it.first())).copy(alpha = AHEAD_ALPHA), listOf(it.places())) }
        return ahead + passed
    }

    private fun look(point: TrackPoint) = looks[point.vitals] ?: Vitals.Alive

    private fun lastBefore(time: Long): Int = points.binarySearchBy(time) { it.at }.let { if (it >= 0) it else -it - 2 }.coerceIn(points.indices)

    /** Соседние куски делят общую точку, иначе между ними была бы дыра. */
    private fun runs(all: List<TrackPoint> = points): List<List<TrackPoint>> {
        val result = mutableListOf<MutableList<TrackPoint>>()
        for (point in all) {
            val current = result.lastOrNull()
            if (current == null) {
                result += mutableListOf(point)
            } else {
                current += point
                if (current.first().vitals != point.vitals) result += mutableListOf(point)
            }
        }
        return result.filter { it.size > 1 }
    }

    private fun List<TrackPoint>.places() = map { it.place }

    private companion object {
        const val AHEAD_ALPHA = 0.35f
    }
}
