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
    /** Моё состояние: от него зависят кнопки. `null` без отряда: показывать состояние некому. */
    val vitals: Vitals?,
)

internal fun noticeOf(game: Game, radio: RadioStatus, gps: GpsStatus, recording: Recording): Notice {
    if (game.solo) {
        val track = if (recording.failed) "Трек не пишется" else "Трек пишется"
        return Notice(game.name, "$track · ${gps.short}", listOfNotNull(gps.sentence, recording.sentence).joinToString("\n"), vitals = null)
    }
    val vitals = game.self?.vitals ?: Vitals.Alive
    val nearby = game.others.count { it.link != null }
    val details = listOfNotNull(
        vitals.sentence,
        when {
            game.lockedOut -> "Код отряда сменился, попросите у своих новый"
            radio != RadioStatus.Ready -> radio.trouble
            nearby == 0 -> "Никого на связи, подойдите к своим"
            else -> "На связи ${people(nearby)}, всего в отряде ${game.people.size}"
        },
        gps.sentence,
        recording.sentence,
    )
    return Notice(game.name, summary(game.lockedOut, radio, gps, nearby), details.joinToString("\n"), vitals)
}

private fun summary(lockedOut: Boolean, radio: RadioStatus, gps: GpsStatus, nearby: Int): String {
    val link = when {
        lockedOut -> "Код отряда сменился"
        radio == RadioStatus.Off && gps == GpsStatus.Off -> return "Bluetooth и GPS выключены"
        radio == RadioStatus.Denied && gps == GpsStatus.Denied -> return "Bluetooth и GPS не разрешены"
        radio != RadioStatus.Ready -> radio.trouble
        nearby == 0 -> "Никого на связи"
        else -> "На связи ${people(nearby)}"
    }
    return "$link · ${gps.short}"
}

private val Vitals.sentence: String?
    get() = when (this) {
        Vitals.Alive -> null
        Vitals.Wounded -> "Вы ранены"
        Vitals.Dead -> "Вы мертвы"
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
        is GpsStatus.Found -> "${satellites(satellites)}, точность ${accuracy.roundToInt()} м"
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
        is GpsStatus.Found -> satellites(satellites)
    }

private fun people(count: Int) = "$count ${if (count.isFew) "человека" else "человек"}"

private fun satellites(count: Int) = "$count " + when {
    count % 10 == 1 && count % 100 != 11 -> "спутник"
    count.isFew -> "спутника"
    else -> "спутников"
}

private val Int.isFew: Boolean get() = this % 10 in 2..4 && this % 100 !in 12..14
