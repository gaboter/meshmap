package app.meshmap.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/** С какой стороны от знака стоит подпись. Первые удобнее. */
internal enum class LabelSide { Right, Left, Below, Above }

/** Знак на экране и размер его подписи. `null`: подписи нет. [gap]: от середины знака до подписи. */
internal class LabelledSign(val at: Offset, val label: Size?, val gap: Float = 0f)

/** От середины знака до его края, точек. */
private const val SIGN_HALF = 16f

/**
 * Выбирает каждой подписи сторону, где она никого не закрывает. Кому места не нашлось, тот без подписи:
 * знаки важнее. Чем раньше знак в списке, тем раньше он выбирает. Все размеры в точках экрана.
 */
internal fun placeLabels(signs: List<LabelledSign>): List<LabelSide?> {
    val taken = signs.mapTo(mutableListOf()) { Rect(it.at, SIGN_HALF) }
    return signs.mapIndexed { index, sign ->
        val size = sign.label ?: return@mapIndexed null
        val side = LabelSide.entries.firstOrNull { side ->
            val place = sign.labelRect(size, side)
            taken.withIndex().none { (other, rect) -> other != index && rect.overlaps(place) }
        }
        side?.also { taken += sign.labelRect(size, it) }
    }
}

private fun LabelledSign.labelRect(size: Size, side: LabelSide): Rect = when (side) {
    LabelSide.Right -> Rect(Offset(at.x + gap, at.y - size.height / 2), size)
    LabelSide.Left -> Rect(Offset(at.x - gap - size.width, at.y - size.height / 2), size)
    LabelSide.Below -> Rect(Offset(at.x - size.width / 2, at.y + gap), size)
    LabelSide.Above -> Rect(Offset(at.x - size.width / 2, at.y - gap - size.height), size)
}
