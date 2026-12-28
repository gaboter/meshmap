package app.meshmap.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Цвет бойца или состояния. */
@Serializable
public sealed interface Paint {
    /** Номер в палитре приложения. */
    @Serializable @SerialName("ready")
    public data class Ready(val number: Int) : Paint

    /** Свой цвет: `0xRRGGBB`. */
    @Serializable @SerialName("own")
    public data class Own(val rgb: Int) : Paint
}

/** Состояние бойца и вид кнопки, которая его включает. */
@Serializable
public data class Vitals(
    val id: Int,
    val title: String,
    /** Номер рисунка в наборе приложения. */
    val sign: Int,
    val paint: Paint,
) {
    /** Обычное состояние: на карте его не видно. */
    val isAlive: Boolean get() = id == ALIVE

    public companion object {
        public const val ALIVE: Int = 0
        public const val WOUNDED: Int = 1
        public const val DEAD: Int = 2

        /** Обычный вид первых трёх. Совпадает с `Look::standard` в ядре. */
        public val Alive: Vitals = Vitals(ALIVE, "Жив", sign = 11, Paint.Ready(3))
        public val Wounded: Vitals = Vitals(WOUNDED, "Ранен", sign = 2, Paint.Ready(2))
        public val Dead: Vitals = Vitals(DEAD, "Мёртв", sign = 14, Paint.Ready(0))
    }
}
