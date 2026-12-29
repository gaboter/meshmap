package app.meshmap.feature.settings

import app.meshmap.design.formatAge
import app.meshmap.engine.Game
import app.meshmap.engine.Pace

private const val MINUTE_MS = 60_000L

/** Ступени ползунков. Границы проверяет и ядро: `pace.rs`. */
internal val Pace.Companion.EVERY: List<Int> get() = listOf(15, 20, 25, 30, 60, 120, 300)
internal val Pace.Companion.DRIFT: List<Int> get() = listOf(3, 5, 7, 10, 15, 20, 30)
internal val Pace.Companion.PAUSE: List<Int> get() = listOf(1, 2, 3, 5, 7, 10, 15)

internal fun formatPause(seconds: Int): String = if (seconds < 60) "$seconds с" else "${seconds / 60} мин"

/** Одной строкой: «Место бойца раз в 5–30 с». */
internal val Pace.summary: String
    get() {
        val most = formatPause(everySecs)
        val span = when {
            pauseSecs == everySecs -> most
            everySecs < 60 -> "$pauseSecs–$most"
            else -> "${formatPause(pauseSecs)} – $most"
        }
        return "Место бойца раз в $span"
    }

/** Кто и когда задал частоту. `null`: её ещё не меняли. */
internal fun Game.paceAuthor(now: Long): String? {
    val (by, at) = (pace.setBy ?: return null) to (pace.setAt ?: return null)
    val who = when {
        by == me -> "Задали вы"
        players.any { it.id == by && it.server } -> "Задал сервер"
        else -> "Задал капитан"
    }
    val age = now - at
    return "$who, ${if (age < MINUTE_MS) "только что" else formatAge(age)}"
}

/** Скольких бойцов из остальных сейчас слышно: «7 из 9». */
internal fun Game.reach(now: Long): String = "${others.count { now - it.lastHeard < pace.freshMs }} из ${others.size}"
