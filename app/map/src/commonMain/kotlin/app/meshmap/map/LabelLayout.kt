package app.meshmap.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/** С какой стороны от знака стоит подпись. Первые удобнее. */
internal enum class LabelSide(/** Градусы от верха экрана по часовой стрелке. */ val angle: Double) { Right(90.0), Left(270.0), Below(180.0), Above(0.0) }

/** Знак на экране и размер его подписи. `null`: подписи нет. [gap]: от середины знака до подписи с этой стороны. */
internal class LabelledSign(val at: Offset, val label: Size?, val gap: (LabelSide) -> Float = { 0f })

/** Выбранное место подписи. */
internal data class LabelPlace(val side: LabelSide, val gap: Float)

/** От середины знака до его края, точек. */
private const val SIGN_HALF = 16f

/**
 * Выбирает каждой подписи сторону, где она никого не закрывает. Кому места не нашлось, тот без подписи:
 * знаки важнее. Чем раньше знак в списке, тем раньше он выбирает. Все размеры в точках экрана.
 */
internal fun placeLabels(signs: List<LabelledSign>): List<LabelPlace?> {
    val taken = signs.mapTo(mutableListOf()) { Rect(it.at, SIGN_HALF) }
    return signs.mapIndexed { index, sign ->
        val size = sign.label ?: return@mapIndexed null
        val side = LabelSide.entries.firstOrNull { side ->
            val place = sign.labelRect(size, side)
            taken.withIndex().none { (other, rect) -> other != index && rect.overlaps(place) }
        }
        side?.let {
            taken += sign.labelRect(size, it)
            LabelPlace(it, sign.gap(it))
        }
    }
}

private fun LabelledSign.labelRect(size: Size, side: LabelSide): Rect {
    val gap = gap(side)
    val corner = when (side) {
        LabelSide.Right -> Offset(at.x + gap, at.y - size.height / 2)
        LabelSide.Left -> Offset(at.x - gap - size.width, at.y - size.height / 2)
        LabelSide.Below -> Offset(at.x - size.width / 2, at.y + gap)
        LabelSide.Above -> Offset(at.x - size.width / 2, at.y - gap - size.height)
    }
    return Rect(corner, size)
}
