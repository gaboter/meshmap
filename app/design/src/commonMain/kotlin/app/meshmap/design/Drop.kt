package app.meshmap.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import app.meshmap.engine.Vitals
import kotlin.math.PI
import kotlin.math.acos
import androidx.compose.ui.geometry.Size as PixelSize

/** Сторона рисунка капли. Середина круглой части стоит в центре: там сам боец, и вокруг него капля поворачивается. */
private const val GRID = 44f

/** Капля в сетке [GRID]. Нос смотрит вверх, а пока курс неизвестен, его нет. */
public abstract class DropPainter internal constructor(private val radius: Float, private val nose: Float, directed: Boolean) : Painter() {
    override val intrinsicSize: PixelSize = PixelSize.Unspecified

    private val shape = Path().apply {
        val circle = Rect(Offset(GRID / 2, GRID / 2), radius)
        if (directed) {
            // Бока носа касаются круга, поэтому излома нет.
            val half = (acos(radius / nose) * 180 / PI).toFloat()
            moveTo(circle.center.x, circle.center.y - nose)
            arcTo(circle, startAngleDegrees = half - 90, sweepAngleDegrees = 360 - half * 2, forceMoveTo = false)
            close()
        } else {
            addOval(circle)
        }
    }

    final override fun DrawScope.onDraw() {
        scale(size.minDimension / GRID, pivot = Offset.Zero) { drawDrop(shape) }
    }

    internal abstract fun DrawScope.drawDrop(shape: Path)
}

/** Я: капля крупнее, чем у остальных, с точкой в середине. Состояние показывает рамка. */
public class MePainter(
    private val color: Color,
    private val colors: Palette,
    private val vitals: Vitals = Vitals.Alive,
    /** GPS сейчас молчит, место последнее известное: внутри пусто. */
    private val hollow: Boolean = false,
    directed: Boolean = true,
) : DropPainter(radius = 13f, nose = 21.27f, directed) {
    override fun DrawScope.drawDrop(shape: Path) {
        drawPath(shape, if (hollow) colors.outline else color)
        val frame = colors.of(vitals) ?: color.takeIf { hollow }
        // Рамка целиком внутри капли: половину линии срезает её край.
        if (frame != null) clipPath(shape) { drawPath(shape, frame, style = Stroke(FRAME * 2)) }
        drawCircle(if (hollow) color else colors.onDead, DOT, Offset(GRID / 2, GRID / 2))
    }

    private companion object {
        const val FRAME = 4f
        const val DOT = 5f
    }
}

/** Другой боец. Знак раненого или мёртвого ложится сверху отдельно: он не поворачивается вместе с каплей. */
public class AllyPainter(
    private val color: Color,
    private val outline: Color,
    /** Данные устарели: капля пустая. */
    private val hollow: Boolean = false,
    directed: Boolean = true,
) : DropPainter(radius = RADIUS - border(hollow) / 2, nose = NOSE - border(hollow) / 2, directed) {
    private val border = Stroke(border(hollow), join = StrokeJoin.Round)

    override fun DrawScope.drawDrop(shape: Path) {
        drawPath(shape, if (hollow) outline else color)
        drawPath(shape, color, style = border)
    }

    private companion object {
        const val RADIUS = 12f
        const val NOSE = 19f

        /** Линия скругляет нос. У пустой капли она толще, чтобы цвет был виден. */
        fun border(hollow: Boolean) = if (hollow) 3f else 2f
    }
}

/** Мой знак вне карты. Капля с носом стоит по высоте ровно посередине. */
@Composable
public fun MeIcon(
    color: Color,
    vitals: Vitals = Vitals.Alive,
    hollow: Boolean = false,
    directed: Boolean = false,
    size: Dp = Size.iconLarge,
) {
    val colors = MeshmapTheme.colors
    val painter = remember(color, colors, vitals, hollow, directed) { MePainter(color, colors, vitals, hollow, directed) }
    DropIcon(painter, size, if (directed) Modifier.offset(y = size / 8) else Modifier)
}

/** Живой боец вне карты: направления там нет. */
@Composable
public fun AllyIcon(color: Color, hollow: Boolean, size: Dp = Size.iconLarge) {
    val outline = MeshmapTheme.colors.outline
    DropIcon(remember(color, outline, hollow) { AllyPainter(color, outline, hollow, directed = false) }, size)
}

/** Поля у капли шире, чем у остальных знаков: рисуем её за край, чтобы круги были одного роста. */
@Composable
private fun DropIcon(painter: Painter, size: Dp, modifier: Modifier = Modifier) =
    Image(painter, contentDescription = null, modifier.size(size).requiredSize(size * (GRID / SIGN_GRID)))

/** Сторона рисунка остальных знаков. */
private const val SIGN_GRID = 32f

/** Цвет состояния. У живого своего нет. */
private fun Palette.of(vitals: Vitals): Color? = when (vitals) {
    Vitals.Alive -> null
    Vitals.Wounded -> medium
    Vitals.Dead -> dead
}
