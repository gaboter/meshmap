package app.meshmap.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.meshmap.engine.Paint
import app.meshmap.engine.Vitals
import kotlin.math.max
import kotlin.math.min

/**
 * Готовые цвета бойцов и состояний. Красный, жёлтый и зелёный те же, что у «Мёртв», «Ранен» и «Жив».
 *
 * Между телефонами ходит номер, поэтому порядок менять нельзя, а новые цвета добавляются в конец.
 */
public enum class UnitColor(public val title: String, internal val night: Color, internal val day: Color = night) {
    Red("Красный", Color(0xFFD8322A), Color(0xFFDC2F26)),
    Orange("Оранжевый", Color(0xFFF07A22), Color(0xFFD87400)),
    Yellow("Жёлтый", Color(0xFFF5B740), Color(0xFFD9AA00)),
    Green("Зелёный", Color(0xFF4CC38A), Color(0xFF00A152)),
    Teal("Бирюзовый", Color(0xFF009C9C)),
    Azure("Голубой", Color(0xFF5CC4F5), Color(0xFF1EA8F5)),
    Blue("Синий", Color(0xFF3F6AE8)),
    Violet("Фиолетовый", Color(0xFF8A3CFC)),
    Pink("Розовый", Color(0xFFFC3C9C)),
    Brown("Коричневый", Color(0xFFA0683C), Color(0xFF80502C)),
    ;

    public val paint: Paint get() = Paint.Ready(ordinal)
}

public fun Palette.of(paint: Paint): Color = when (paint) {
    is Paint.Ready -> UnitColor.entries[paint.number.mod(UnitColor.entries.size)].let { if (night) it.night else it.day }
    is Paint.Own -> Color(0xFF000000 or paint.rgb.toLong())
}

/** Цвет позывного или следа. Живой остаётся своего цвета, [alive]. */
public fun Palette.of(vitals: Vitals, alive: Color): Color = if (vitals.isAlive) alive else of(vitals.paint)

/** Чёрный или белый рисунок поверх [color]: тот, который лучше видно. Почти равные решает тема. */
internal fun Palette.inkOn(color: Color): Color {
    val white = contrast(onDead, color)
    val black = contrast(ink, color)
    val alike = max(white, black) < min(white, black) * ALIKE
    return if (if (alike) night else white > black) onDead else ink
}

/** Точка на моей капле. На готовых цветах она белая везде, где белую видно. */
internal fun Palette.dotOn(paint: Paint): Color {
    val color = of(paint)
    return if (paint is Paint.Ready && contrast(onDead, color) >= VISIBLE) onDead else inkOn(color)
}

/** Контраст по формуле WCAG. */
private fun contrast(one: Color, other: Color): Float {
    val a = one.luminance() + 0.05f
    val b = other.luminance() + 0.05f
    return max(a, b) / min(a, b)
}

private const val ALIKE = 1.1f
private const val VISIBLE = 3f
