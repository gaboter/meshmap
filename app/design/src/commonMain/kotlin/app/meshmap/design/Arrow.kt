package app.meshmap.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.Size as PixelSize

/** Моя стрелка. [hollow]: GPS сейчас молчит, место последнее известное, поэтому внутри пусто. */
public class ArrowPainter(private val color: Color, private val outline: Color, private val hollow: Boolean = false) : Painter() {
    override val intrinsicSize: PixelSize = PixelSize.Unspecified

    private val path = PathParser().parsePathString("M16 5L25 26L16 21.5L7 26L16 5Z").toPath()

    override fun DrawScope.onDraw() {
        scale(size.minDimension / GRID, pivot = Offset.Zero) {
            drawPath(path, outline, style = line(width = 6f))
            drawPath(path, if (hollow) outline else color)
            drawPath(path, color, style = line(width = 2f))
        }
    }

    private fun line(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

    private companion object {
        const val GRID = 32f
    }
}

@Composable
public fun ArrowIcon(color: Color, hollow: Boolean = false, size: Dp = Size.iconLarge, modifier: Modifier = Modifier) {
    val outline = MeshmapTheme.colors.outline
    Image(remember(color, outline, hollow) { ArrowPainter(color, outline, hollow) }, contentDescription = null, modifier.size(size))
}
