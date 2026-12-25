package app.meshmap.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as PixelSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp

/**
 * Живой боец: кружок его цвета. Сектор смотрит вверх, туда же, куда моя стрелка, и не длиннее её:
 * размеры заданы в той же сетке 32 на 32, что и у остальных знаков.
 */
public class AllyPainter(
    private val color: Color,
    private val outline: Color,
    /** Данные устарели: кружок пустой. */
    private val old: Boolean = false,
    /** Известно, куда боец идёт. */
    private val directed: Boolean = true,
) : Painter() {
    override val intrinsicSize: PixelSize = PixelSize.Unspecified

    override fun DrawScope.onDraw() {
        val unit = size.minDimension / GRID
        if (directed) {
            sector(outline.copy(alpha = 0.6f), REACH * unit)
            sector(color.copy(alpha = if (old) 0.4f else 0.65f), (REACH - 1) * unit)
        }
        drawCircle(outline, (RADIUS + BORDER) * unit)
        if (old) drawCircle(color, (RADIUS - BORDER / 2) * unit, style = Stroke(BORDER * unit)) else drawCircle(color, RADIUS * unit)
    }

    private fun DrawScope.sector(color: Color, radius: Float) = drawArc(
        color, startAngle = -90 - ANGLE / 2, sweepAngle = ANGLE, useCenter = true,
        topLeft = center - Offset(radius, radius), size = PixelSize(radius * 2, radius * 2),
    )

    private companion object {
        const val GRID = 32f
        const val RADIUS = 6.5f
        const val BORDER = 1.5f
        /** От середины знака до острия стрелки. */
        const val REACH = 14f
        const val ANGLE = 80f
    }
}

/** Живой боец в списке. Направления там нет, поэтому кружок крупнее: ростом со стрелку. */
@Composable
public fun AllyIcon(color: Color, old: Boolean, size: Dp = Size.iconLarge, modifier: Modifier = Modifier) {
    val outline = MeshmapTheme.colors.outline
    Image(remember(color, outline, old) { AllyPainter(color, outline, old, directed = false) }, contentDescription = null, modifier.size(size).scale(1.5f))
}
