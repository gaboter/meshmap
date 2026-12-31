package app.meshmap.session

import app.meshmap.engine.Game
import app.meshmap.engine.Recording
import app.meshmap.engine.Vitals
import kotlin.math.roundToInt

/** Уведомление, которое висит, пока приложение работает в фоне. */
public data class Notice(
    val title: String,
    /** Свёрнутое: одна строка. */
    val text: String,
    /** Развёрнутое. */
    val details: String,
    /** Состояния, на которые можно перейти. Без отряда пусто: показывать состояние некому. */
    val buttons: List<Vitals> = emptyList(),
)

/** [buttons]: мои кнопки состояния по порядку. */
internal fun noticeOf(game: Game, radio: RadioStatus, gps: GpsStatus, recording: Recording, buttons: List<Vitals>): Notice {
    if (game.solo) {
        val track = if (recording.failed) "Трек не пишется" else "Трек пишется"
        return Notice(game.name, "$track · ${gps.short}", listOfNotNull(gps.sentence, recording.sentence).joinToString("\n"))
    }
    val vitals = game.self?.vitals ?: Vitals.Alive
    val nearby = game.others.count { it.link != null }
    val details = listOfNotNull(
        vitals.title.takeUnless { vitals.isAlive },
        when {
            game.lockedOut -> "Код отряда сменился, попросите у своих новый"
            radio != RadioStatus.Ready -> radio.trouble
            nearby == 0 -> "Рядом никого, подойдите к своим"
            else -> "Рядом $nearby из ${game.people.size}"
        },
        gps.sentence,
        recording.sentence,
    )
    return Notice(game.name, summary(game.lockedOut, radio, gps, nearby), details.joinToString("\n"), nextVitals(vitals, buttons))
}

/** Android показывает три кнопки, и одна занята «Закрыть». Первой стоит «Жив». Мёртвый может только ожить. */
private fun nextVitals(now: Vitals, buttons: List<Vitals>): List<Vitals> {
    val (alive, others) = buttons.filter { it.id != now.id }.partition { it.isAlive }
    return if (now.id == Vitals.DEAD) alive else (alive + others).take(VITALS_BUTTONS)
}

private const val VITALS_BUTTONS = 2

private fun summary(lockedOut: Boolean, radio: RadioStatus, gps: GpsStatus, nearby: Int): String {
    val link = when {
        lockedOut -> "Код отряда сменился"
        radio == RadioStatus.Off && gps == GpsStatus.Off -> return "Bluetooth и GPS выключены"
        radio == RadioStatus.Denied && gps == GpsStatus.Denied -> return "Bluetooth и GPS не разрешены"
        radio != RadioStatus.Ready -> radio.trouble
        nearby == 0 -> "Рядом никого"
        else -> "Рядом ${people(nearby)}"
    }
    return "$link · ${gps.short}"
}

private val RadioStatus.trouble: String
    get() = when (this) {
        RadioStatus.Denied -> "Bluetooth не разрешён"
        RadioStatus.Unsupported -> "Bluetooth не поддерживается"
        RadioStatus.Off, RadioStatus.Ready -> "Bluetooth выключен"
    }

private val GpsStatus.sentence: String
    get() = when (this) {
        is GpsStatus.Searching -> "Ищем спутники, нужно открытое небо"
        is GpsStatus.Found -> satellites?.let { "${satellites(it)}, точность ${accuracy.roundToInt()} м" } ?: accuracyText
        GpsStatus.Off, GpsStatus.Denied -> short
    }

private val Recording.sentence: String?
    get() = when {
        failed -> "Трек не пишется: нет места"
        on -> "Трек пишется"
        else -> null
    }

private val GpsStatus.short: String
    get() = when (this) {
        GpsStatus.Off -> "GPS выключен"
        GpsStatus.Denied -> "GPS не разрешён"
        is GpsStatus.Searching -> "ищем спутники"
        is GpsStatus.Found -> satellites?.let(::satellites) ?: accuracyText
    }

private val GpsStatus.Found.accuracyText get() = "Точность ${accuracy.roundToInt()} м"

private fun people(count: Int) = "$count ${if (count.isFew) "человека" else "человек"}"

private fun satellites(count: Int) = "$count " + when {
    count % 10 == 1 && count % 100 != 11 -> "спутник"
    count.isFew -> "спутника"
    else -> "спутников"
}

private val Int.isFew: Boolean get() = this % 10 in 2..4 && this % 100 !in 12..14
