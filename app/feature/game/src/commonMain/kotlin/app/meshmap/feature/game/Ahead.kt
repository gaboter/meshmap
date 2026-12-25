package app.meshmap.feature.game

import app.meshmap.engine.Game
import app.meshmap.engine.Player
import app.meshmap.geo.shifted

/** Дольше идущий человек не молчит: телефон сообщает место не реже раза в 30 секунд. */
private const val MAX_SILENCE_MS = 30_000L

/**
 * Бойцы там, где они должны быть сейчас.
 *
 * Чтобы беречь эфир, телефон идущего молчит, пока тот держит скорость и курс, и подаёт голос,
 * только если ушёл от расчётного места дальше 10 м (`tracker.rs` в ядре). Поэтому между
 * сообщениями ведём бойцов сами. Кто замолчал надолго, стоит там, где его слышали.
 */
internal fun Game.ahead(now: Long): Game = copy(players = players.map { if (it.id == me) it else it.ahead(now) })

private fun Player.ahead(now: Long): Player {
    val course = heading ?: return this
    val silence = (now - (placeAt ?: return this)).coerceAtLeast(0)
    if (speed == 0.0 || silence > FRESH_MS) return this
    return copy(place = place?.shifted(course, speed * silence.coerceAtMost(MAX_SILENCE_MS) / 1000))
}
