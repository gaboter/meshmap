package app.meshmap.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.meshmap.geo.turn
import app.meshmap.geo.turnBetween
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

private const val FRAME_MS = 33L

/** Какую часть оставшегося поворота стрелка проходит за кадр. Весь поворот занимает около трети секунды. */
private const val SHARE = 0.35
private const val CLOSE = 1.0

/** Следующий кадр плавного поворота. */
private fun closer(from: Double, goal: Double): Double =
    if (turnBetween(from, goal) < CLOSE) goal else (from + turn(from, goal) * SHARE).mod(360.0)

/** Плавные повороты: направления приходят рывками, а стрелки доходят до них постепенно. */
internal class Turns {
    private var goals = emptyMap<Long, Double>()
    private var shown = emptyMap<Long, Double>()

    /** Что рисовать сейчас, градусы от севера. */
    operator fun get(id: Long): Double? = shown[id]

    /** Новые направления. Кого раньше не было, тот сразу смотрит куда надо. */
    fun aim(goals: Map<Long, Double>) {
        this.goals = goals
        shown = goals.mapValues { (id, goal) -> shown[id] ?: goal }
    }

    fun jump(goals: Map<Long, Double>) {
        this.goals = goals
        shown = goals
    }

    /** Поворачивает всех понемногу и после каждого шага зовёт [show]. */
    suspend fun run(show: () -> Unit) {
        while (step()) {
            show()
            delay(FRAME_MS)
        }
    }

    /** `false`: все уже смотрят куда надо. */
    fun step(): Boolean {
        if (shown == goals) return false
        shown = goals.mapValues { (id, goal) -> closer(shown.getValue(id), goal) }
        return true
    }
}

/** Моя стрелка: плавно идёт за взглядом. */
@Stable
internal class MyArrow {
    /** Градусы от севера. `null`, пока взгляд неизвестен. */
    var degrees: Double? by mutableStateOf(null)
        private set

    suspend fun follow(gaze: Flow<Double?>) = gaze.filterNotNull().collectLatest { goal ->
        var now = degrees ?: goal
        // Мелкое дрожание рук не должно перерисовывать экран.
        if (degrees != null && turnBetween(now, goal) < STEADY_HAND) return@collectLatest
        while (now != goal) {
            now = closer(now, goal)
            degrees = now
            delay(FRAME_MS)
        }
        degrees = goal
    }

    private companion object {
        const val STEADY_HAND = 3.0
    }
}
