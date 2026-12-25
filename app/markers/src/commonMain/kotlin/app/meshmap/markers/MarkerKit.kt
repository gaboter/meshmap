package app.meshmap.markers

import androidx.compose.runtime.Immutable
import app.meshmap.engine.MarkerKind
import app.meshmap.files.PickedFile
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Метка, которую можно поставить: общая для всех или своя. */
@Serializable
public sealed interface Choice {
    @Serializable @SerialName("common")
    public data class Common(val kind: MarkerKind) : Choice

    /** Рисунок своей метки лежит отдельно, см. [MarkerKits.picture]. */
    @Serializable @SerialName("own")
    public data class Own(val id: String, val title: String) : Choice
}

/** Что стоит в колесе и что лежит в запасе. */
@Immutable
@Serializable
public data class MarkerKit(val wheel: List<Choice>, val spare: List<Choice> = emptyList()) {
    public val own: List<Choice.Own> get() = (wheel + spare).filterIsInstance<Choice.Own>()
    public val hasRoom: Boolean get() = wheel.size < WHEEL_SIZE
    public val canShrink: Boolean get() = wheel.size > WHEEL_MIN

    /**
     * Ставит метку на место [slot] в колесе. Метка из колеса меняется с той, что там стоит. Метка из запаса
     * занимает пустое место в конце, а с занятого прежняя уходит в запас.
     */
    public fun place(choice: Choice, slot: Int): MarkerKit {
        val previous = wheel.getOrNull(slot)
        return when {
            choice in wheel -> if (previous == null) this else copy(wheel = wheel.swapped(choice, previous))
            previous != null -> MarkerKit(wheel.swapped(choice, previous), spare.swapped(choice, previous))
            hasRoom -> MarkerKit(wheel + choice, spare - choice)
            else -> this
        }
    }

    /** Убирает метку с колеса. В запасе она первая, чтобы её сразу было видно. */
    public fun toSpare(choice: Choice): MarkerKit =
        if (choice in wheel && canShrink) MarkerKit(wheel - choice, listOf(choice) + spare) else this

    /** Новая метка ждёт в запасе: колесо меняет только сам игрок. */
    public fun add(choice: Choice): MarkerKit = copy(spare = spare + choice)

    /** Если колесо стало меньше [WHEEL_MIN], его дополняют метки из запаса. */
    public fun delete(choices: Collection<Choice.Own>): MarkerKit {
        val left = wheel - choices.toSet()
        val waiting = spare - choices.toSet()
        val needed = (WHEEL_MIN - left.size).coerceAtLeast(0)
        return MarkerKit(left + waiting.take(needed), waiting.drop(needed))
    }

    public companion object {
        public const val WHEEL_SIZE: Int = 8

        /** Меньше двух сегментов колесо уже не похоже на колесо. */
        public const val WHEEL_MIN: Int = 2

        public val Default: MarkerKit = MarkerKit(MarkerKind.entries.map(Choice::Common))
    }
}

/** Метка из чужого набора. */
@Immutable
public class SharedMarker(public val title: String, public val picture: ByteArray)

public interface MarkerKits {
    public val kit: StateFlow<MarkerKit>

    /** Набор, который открыли, но ещё не добавили. */
    public val opened: StateFlow<List<SharedMarker>>

    public fun picture(id: String): ByteArray?
    public fun save(kit: MarkerKit)

    /** [picture]: готовый маленький рисунок. */
    public suspend fun add(title: String, picture: ByteArray)

    /** Собирает файл с выбранными метками и возвращает его путь. */
    public suspend fun export(markers: List<Choice.Own>): String

    /** `false`, если это не набор меток. */
    public suspend fun open(file: PickedFile): Boolean

    /** Рисунок по сети идёт целиком, поэтому большим быть не может. */
    public companion object {
        public const val PICTURE_BYTES: Int = 8 * 1024
        public const val PICTURE_SIDE: Int = 128
    }
}

private fun List<Choice>.swapped(one: Choice, other: Choice): List<Choice> = map {
    when (it) {
        one -> other
        other -> one
        else -> it
    }
}
