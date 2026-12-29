package app.meshmap.feature.game

import app.meshmap.engine.Game
import app.meshmap.engine.Player
import app.meshmap.engine.SquadPace
import app.meshmap.geo.shifted

/** Столько ведём бойца сами, даже если место шлют чаще: сообщение могло потеряться. */
private const val LEAST_LEAD_MS = 30_000L

/**
 * Бойцы там, где они должны быть сейчас.
 *
 * Чтобы беречь эфир, телефон идущего молчит, пока тот держит скорость и курс, и подаёт голос,
 * только если ушёл от расчётного места дальше, чем разрешает частота обмена (`tracker.rs` в ядре). Поэтому между
 * сообщениями ведём бойцов сами. Кто замолчал надолго, стоит там, где его слышали.
 */
internal fun Game.ahead(now: Long): Game = copy(players = players.map { if (it.id == me) it else it.ahead(now, pace) })

private fun Player.ahead(now: Long, pace: SquadPace): Player {
    val course = course ?: return this
    val silence = (now - (placeAt ?: return this)).coerceAtLeast(0)
    if (speed == 0.0 || silence > pace.freshMs) return this
    val lead = silence.coerceAtMost(maxOf(LEAST_LEAD_MS, pace.rule.everySecs * 1000L))
    return copy(place = place?.shifted(course, speed * lead / 1000))
}
