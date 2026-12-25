package app.meshmap.map

import kotlin.math.abs

/**
 * Масштаб, к которому карта едет после нажатия «+» или «−» или к показанному месту.
 *
 * Пока она не доехала, её настоящий масштаб промежуточный. От него нельзя считать ни
 * следующее нажатие, ни движение вслед за игроком: карта застряла бы на полпути.
 */
internal class ZoomGoal(private val range: ClosedFloatingPointRange<Double>) {

    private var goal: Double? = null

    fun step(from: Double, by: Double): Double = aim(orElse(from) + by)

    fun aim(at: Double): Double = at.coerceIn(range).also { goal = it }

    fun orElse(current: Double): Double = goal ?: current

    /** Движение кончилось. Если карта чуть-чуть не доехала, цель остаётся, и её доведёт следующее движение. */
    fun arrived(at: Double) {
        if (goal?.let { abs(it - at) < CLOSE } == true) goal = null
    }

    /** Масштаб взяли в руки. */
    fun forget() {
        goal = null
    }

    private companion object {
        const val CLOSE = 0.001
    }
}
