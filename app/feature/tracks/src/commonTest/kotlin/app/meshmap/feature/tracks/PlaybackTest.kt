package app.meshmap.feature.tracks

import androidx.compose.ui.graphics.Color
import app.meshmap.engine.Place
import app.meshmap.engine.Track
import app.meshmap.engine.TrackPoint
import app.meshmap.engine.Vitals
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackTest {

    private fun point(at: Long, north: Double, vitals: Vitals = Vitals.Alive) = TrackPoint(at, Place(north, 0.0), vitals.id)

    private fun playback(points: List<TrackPoint>) = Playback(Track(listOf(Vitals.Alive, Vitals.Wounded), points))

    private val playback = playback(
        listOf(point(0, 0.0), point(10, 1.0), point(20, 2.0, Vitals.Wounded), point(30, 3.0, Vitals.Wounded), point(40, 4.0)),
    )

    @Test
    fun place_between_points_is_interpolated() {
        val unit = playback.at(5)
        assertEquals(0.5, unit.place.lat, 1e-9)
        assertEquals(0.0, checkNotNull(unit.heading), 1e-9)
        assertEquals(Vitals.Wounded, playback.at(25).vitals)
        assertEquals(4.0, playback.at(100).place.lat, 1e-9)
        assertEquals(0.0, playback.at(-5).place.lat, 1e-9)
    }

    @Test
    fun scale_covers_the_whole_time() {
        assertEquals(listOf(Vitals.Alive to 0L..20L, Vitals.Wounded to 20L..40L), playback.stretches.map { it.vitals to it.from..it.to })
    }

    @Test
    fun path_is_split_at_the_current_moment() {
        val trails = playback.trails(5) { Color.White }
        val passed = trails.filter { it.color.alpha == 1f }.flatMap { it.segments }.flatten()
        assertEquals(0.5, passed.maxOf { it.lat }, 1e-9)
        assertEquals(0.5, trails.filter { it.color.alpha < 1f }.flatMap { it.segments }.flatten().minOf { it.lat }, 1e-9)
    }

    /** Каждый шаг того цвета, каким я был, когда его сделал. Ранение красит только следующие. */
    @Test
    fun new_vitals_do_not_repaint_the_past() {
        val colors = mapOf(Vitals.Alive to Color.Blue, Vitals.Wounded to Color.Yellow)
        fun passed(time: Long) = playback.trails(time, colors::getValue).filter { it.color.alpha == 1f }
            .map { trail -> trail.color to trail.segments.single().map { it.lat } }

        assertEquals(listOf(Color.Blue to listOf(0.0, 1.0, 2.0)), passed(19).map { (color, path) -> color to path.map { it.roundToInt().toDouble() } })
        assertEquals(listOf(Color.Blue to listOf(0.0, 1.0, 2.0), Color.Yellow to listOf(2.0, 2.5)), passed(25))
        assertEquals(Color.Blue to listOf(0.0, 1.0, 2.0), passed(100).first())
    }

    @Test
    fun short_wound_is_kept_on_a_long_track() {
        val long = List(5_001) { index -> point(index.toLong(), index / 1000.0, if (index == 1_000) Vitals.Wounded else Vitals.Alive) }
        assertEquals(listOf(Vitals.Alive, Vitals.Wounded, Vitals.Alive), playback(long).stretches.map { it.vitals })
    }
}
