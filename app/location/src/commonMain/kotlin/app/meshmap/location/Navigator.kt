package app.meshmap.location

import kotlinx.coroutines.flow.StateFlow

/** Где я и куда смотрю. */
public interface Navigator {
    public val state: StateFlow<GpsState>
    public val fix: StateFlow<GpsFix?>

    /** Куда смотрит человек, градусы от истинного севера. `null`, пока направление неизвестно. */
    public val heading: StateFlow<Double?>

    public fun start()
    public fun stop()

    /** Карта на экране. Только тогда и нужно знать, куда человек смотрит. */
    public fun setWatched(watched: Boolean)

    /** Перечитать состояние, например когда игрок дал разрешение. */
    public fun refresh()
}

public data class GpsFix(
    val lat: Double,
    val lon: Double,
    /** Радиус, в который место попадает с вероятностью 68%, метры. */
    val accuracy: Double,
    val speed: Double,
    /** Куда человек идёт. У того, кто встал, остаётся прежнее направление. Градусы от севера, `null`, пока он никуда не шёл. */
    val course: Double?,
    val gpsTimeMs: Long,
)

public sealed interface GpsState {
    public data object Off : GpsState
    public data object Denied : GpsState

    /** [satellites]: по скольким спутникам посчитано место. `null`: iPhone этого не сообщает. */
    public data class Searching(val satellites: Int?) : GpsState
    public data class Found(val satellites: Int?, val accuracy: Double) : GpsState
}
