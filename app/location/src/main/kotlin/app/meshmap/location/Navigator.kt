package app.meshmap.location

import kotlinx.coroutines.flow.StateFlow

/** Где я и куда смотрю. */
interface Navigator {
    val state: StateFlow<GpsState>
    val fix: StateFlow<GpsFix?>

    /** Куда смотрит телефон, градусы от истинного севера. `null`, пока направление неизвестно. */
    val heading: StateFlow<Double?>

    fun start()
    fun stop()

    /** Компас нужен, только пока карта поворачивается за взглядом. */
    fun setCompassEnabled(enabled: Boolean)

    /** Перечитать состояние, например когда игрок дал разрешение. */
    fun refresh()
}

data class GpsFix(
    val lat: Double,
    val lon: Double,
    /** Радиус, в который место попадает с вероятностью 68%, метры. */
    val accuracy: Double,
    val speed: Double,
    /** Куда идёт человек по расчёту приёмника, градусы от севера. `null`, если он стоит. */
    val course: Double?,
    val gpsTimeMs: Long,
)

sealed interface GpsState {
    data object Off : GpsState
    data object Denied : GpsState

    /** [satellites]: по скольким спутникам посчитано место. */
    data class Searching(val satellites: Int) : GpsState
    data class Found(val satellites: Int, val accuracy: Double) : GpsState
}
