package app.meshmap.feature.entry

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import app.meshmap.design.AllyPainter
import app.meshmap.design.MePainter
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.UnitColor
import app.meshmap.design.VitalsSign
import app.meshmap.design.drawVitals
import app.meshmap.design.of
import app.meshmap.design.rememberGlyphPainter
import app.meshmap.engine.Paint
import app.meshmap.engine.Vitals
import app.meshmap.feature.entry.resources.Res
import app.meshmap.feature.entry.resources.scenery
import app.meshmap.feature.entry.resources.scenery_day
import org.jetbrains.compose.resources.painterResource

/** Боец на картинке. Координаты от меня, в точках макета. [wide]: место в горизонтальном виде, если оно другое. */
private class Figure(
    val x: Float,
    val y: Float,
    val heading: Float,
    val vitals: Vitals = Vitals.Alive,
    val wide: Offset = Offset(x, y) * 0.8f,
    /** `null`: общий цвет отряда на заставке. */
    val paint: Paint? = null,
)

private val ME = Figure(0f, 0f, 93f)
private val KEDR = Figure(-75f, -50f, 100f)
private val LIS = Figure(-241f, -44f, 80f)
private val GROM = Figure(-73f, -141f, 150f, wide = Offset(-168f, -168f))
private val SHUM = Figure(79f, -71f, 55f)
private val BOR = Figure(64f, 43f, 70f)
private val DOK = Figure(-23f, 65f, 120f, Vitals.Wounded)
private val SEVER = Figure(17f, 193f, 20f, Vitals.Dead, wide = Offset(49f, 116f), UnitColor.Violet.paint)

private val LINKS = listOf(
    ME to KEDR, ME to SHUM, ME to BOR, ME to DOK, KEDR to LIS, LIS to GROM, DOK to SEVER, SHUM to BOR,
)
private val FIGURES = listOf(LIS, KEDR, GROM, SHUM, BOR, DOK, SEVER, ME)
private const val DROP = 55f
private const val SIGN = 30f
private val RANGES = listOf(80f, 150f, 230f)

/** Размер рисунка карты и моё место на нём, в точках макета. */
private val MAP_SIZE = Size(800f, 720f)
private val ME_ON_MAP = Offset(308f, 268f)

/** Верх логотипа от низа экрана, когда под ним все кнопки. */
private val LOGO_TOP = 293.dp

/** Отряд, соединённый линиями связи. Фон первого экрана. */
@Composable
internal fun SquadScenery(landscape: Boolean) {
    val colors = MeshmapTheme.colors
    val map = painterResource(if (colors.night) Res.drawable.scenery else Res.drawable.scenery_day)
    val drops = remember(colors) {
        FIGURES.associateWith { figure ->
            if (figure === ME) MePainter(colors.self, colors) else AllyPainter(figure.paint?.let { colors.of(it) } ?: colors.team, colors.outline)
        }
    }
    val glyphs = listOf(VitalsSign.Cross, VitalsSign.Skull).associateWith { rememberGlyphPainter(it.glyph) }
    Canvas(Modifier.fillMaxSize()) {
        val unit = if (landscape) size.height / 393f else size.width / 393f
        // На низком экране отряд поднимается, чтобы нижний боец не оказался под логотипом.
        val overLogo = size.height - LOGO_TOP.toPx() - (SEVER.y + SIGN) * unit
        val center = if (landscape) Offset(284f, 195f) * unit else Offset(278f * unit, overLogo.coerceIn(size.height * 0.3f, size.height * 0.36f))
        val zoom = if (landscape) unit else unit * 1.25f
        translate(center.x - ME_ON_MAP.x * zoom, center.y - ME_ON_MAP.y * zoom) {
            with(map) { draw(MAP_SIZE * zoom) }
        }
        fade(landscape, colors.window)

        fun Figure.position() = center + (if (landscape) wide else Offset(x, y)) * unit
        RANGES.forEachIndexed { index, radius ->
            drawCircle(colors.own, radius * unit, center, alpha = 0.6f - index * 0.2f, style = Stroke(1.dp.toPx()))
        }
        LINKS.forEach { (a, b) -> drawLine(colors.team, a.position(), b.position(), 1.5.dp.toPx(), alpha = 0.8f) }
        FIGURES.forEach { figure ->
            drawFigure(drops.getValue(figure), figure.position(), figure.heading, DROP * unit)
            if (!figure.vitals.isAlive) {
                val corner = figure.position() - Offset(SIGN, SIGN) * unit / 2f
                inset(corner.x, corner.y, size.width - corner.x - SIGN * unit, size.height - corner.y - SIGN * unit) {
                    drawVitals(figure.vitals, colors, glyphs)
                }
            }
        }
    }
}

private fun DrawScope.drawFigure(painter: Painter, at: Offset, heading: Float, side: Float) {
    translate(at.x - side / 2, at.y - side / 2) {
        rotate(heading, pivot = Offset(side / 2, side / 2)) {
            with(painter) { draw(Size(side, side)) }
        }
    }
}

/** Карта плавно уходит в фон под кнопками. */
private fun DrawScope.fade(landscape: Boolean, color: Color) {
    val clear = color.copy(alpha = 0f)
    drawRect(
        if (landscape) {
            Brush.horizontalGradient(0.38f to clear, 0.58f to color)
        } else {
            Brush.verticalGradient(0.46f to clear, 0.72f to color)
        },
    )
}
