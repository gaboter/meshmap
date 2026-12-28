package app.meshmap.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.meshmap.design.AllyPainter
import app.meshmap.design.Glyph
import app.meshmap.design.MePainter
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Palette
import app.meshmap.design.Radius
import app.meshmap.design.Sign
import app.meshmap.design.VitalsIconSize
import app.meshmap.design.VitalsSign
import app.meshmap.design.drawVitals
import app.meshmap.design.of
import app.meshmap.design.rememberGlyphPainter
import app.meshmap.design.rememberSignPainter
import app.meshmap.design.title
import app.meshmap.engine.Marker
import app.meshmap.engine.Vitals
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Готовит картинки для карты: знаки и подписи с позывными.
 *
 * Подписи рисуем сами, чтобы любые буквы были видны и без интернета: библиотеки карт
 * качают шрифты с сервера.
 */
internal class MapImages(
    private val density: Density,
    private val markers: Map<Sign, Painter>,
    private val glyphs: Map<VitalsSign, Painter>,
    private val measurer: TextMeasurer,
    private val unknown: Painter,
    private val labelStyle: TextStyle,
    private val countStyle: TextStyle,
    private val palette: Palette,
) {
    private val outline = palette.outline

    /** Рисунки появляются не сразу: они читаются из файлов приложения. */
    val ready: Boolean get() = (markers.values + glyphs.values + unknown).all { it.intrinsicSize != Size.Unspecified && it.intrinsicSize.minDimension > 0f }

    fun marker(sign: Sign): ImageBitmap = draw(MARKER_SIZE, MARKER_SIZE) { with(markers.getValue(sign)) { draw(size) } }

    fun vitals(vitals: Vitals): ImageBitmap = draw(VitalsIconSize, VitalsIconSize) { drawVitals(vitals, palette, glyphs) }

    /** Капля бойца без знака состояния. */
    fun unit(unit: MapUnit): ImageBitmap {
        val directed = unit.heading != null
        val paint = unit.paint ?: palette.self
        val painter = if (unit.isMe) {
            MePainter(paint, palette, unit.vitals, hollow = unit.old, directed)
        } else {
            AllyPainter(palette.of(paint), outline, hollow = unit.old, directed)
        }
        return draw(DROP_SIZE, DROP_SIZE) { with(painter) { draw(size) } }
    }

    fun ring(): ImageBitmap = draw(RING_SIZE, RING_SIZE) {
        val width = 2.dp.toPx()
        drawCircle(outline, radius = size.minDimension / 2 - width, style = Stroke(width * 2))
        drawCircle(palette.text, radius = size.minDimension / 2 - width, style = Stroke(width))
    }

    fun label(label: MapLabel): ImageBitmap {
        val text = measure(label)
        val size = labelSize(text)
        return draw(size.width.dp, size.height.dp) {
            drawRoundRect(palette.float, cornerRadius = CornerRadius(Radius.control.toPx()))
            drawText(text, topLeft = Offset(LABEL_PADDING.toPx(), 1.dp.toPx()))
        }
    }

    /** Размер подписи в точках экрана. */
    fun labelSize(label: MapLabel): Size = labelSize(measure(label))

    private fun labelSize(text: TextLayoutResult): Size = with(density) {
        Size(text.size.width.toDp().value + LABEL_PADDING.value * 2, text.size.height.toDp().value + 2)
    }

    private fun measure(label: MapLabel): TextLayoutResult = measurer.measure(
        text = label.text,
        style = labelStyle.copy(color = label.color),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = with(density) { LABEL_MAX_WIDTH.roundToPx() }),
    )

    /** Круг с числом бойцов. [worst] виден в углу. */
    fun group(count: Int, worst: Vitals): ImageBitmap = draw(GROUP_SIZE, GROUP_SIZE) {
        val radius = 24.dp.toPx()
        val border = 3.dp.toPx()
        drawCircle(palette.panel, radius)
        drawCircle(palette.text, radius - border / 2, style = Stroke(border))
        val text = measurer.measure("$count", countStyle.copy(color = palette.text), maxLines = 1)
        drawText(text, topLeft = center - Offset(text.size.width / 2f, text.size.height / 2f))
        if (worst.isAlive) return@draw
        val side = BADGE_SIZE.toPx()
        inset(left = size.width - side, top = 0f, right = 0f, bottom = size.height - side) {
            // Отделяет знак от круга под ним.
            drawCircle(outline)
            inset(BADGE_BORDER.toPx()) { drawVitals(worst, palette, glyphs) }
        }
    }

    /** Свой рисунок метки. Пока он не пришёл, на его месте общий значок. */
    fun own(picture: ImageBitmap?): ImageBitmap = draw(MARKER_SIZE, MARKER_SIZE) {
        val inset = 4.dp.toPx()
        val side = size.width - inset * 2
        val frame = Rect(Offset(inset, inset), Size(side, side))
        val corner = CornerRadius(4.dp.toPx())
        drawRoundRect(outline, Offset(inset / 2, inset / 2), Size(side + inset, side + inset), CornerRadius(6.dp.toPx()))
        if (picture == null) {
            drawRoundRect(palette.raised, frame.topLeft, frame.size, corner)
            translate(frame.left, frame.top) {
                with(unknown) { draw(frame.size, colorFilter = ColorFilter.tint(palette.text)) }
            }
        } else {
            clipPath(Path().apply { addRoundRect(RoundRect(frame, corner)) }) {
                drawImage(
                    picture,
                    dstOffset = IntOffset(frame.left.roundToInt(), frame.top.roundToInt()),
                    dstSize = IntSize(ceil(side).toInt(), ceil(side).toInt()),
                )
            }
        }
    }

    private fun draw(width: Dp, height: Dp, content: DrawScope.() -> Unit): ImageBitmap = with(density) {
        val size = Size(ceil(width.toPx()), ceil(height.toPx()))
        val bitmap = ImageBitmap(size.width.toInt(), size.height.toInt())
        CanvasDrawScope().draw(this, LayoutDirection.Ltr, Canvas(bitmap), size, content)
        bitmap
    }

    companion object {
        private val DROP_SIZE = 44.dp
        private val MARKER_SIZE = 44.dp
        private val RING_SIZE = 60.dp
        private val GROUP_SIZE = 60.dp
        private val BADGE_SIZE = 25.dp
        private val BADGE_BORDER = 2.dp
        private val LABEL_PADDING = 6.dp
        private val LABEL_MAX_WIDTH = 160.dp
        val MARKERS = listOf(Sign.Infantry, Sign.Vehicle, Sign.Mortar, Sign.Sniper, Sign.Danger, Sign.Rally, Sign.Medic, Sign.Ammo)
    }
}

@Composable
internal fun rememberMapImages(): MapImages {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val colors = MeshmapTheme.colors
    val type = MeshmapTheme.type
    val unknown = rememberGlyphPainter(Glyph.Marker)
    val markers = MapImages.MARKERS.associateWith { rememberSignPainter(it) }
    val glyphs = VitalsSign.entries.associateWith { rememberGlyphPainter(it.glyph) }
    return remember(density, measurer, colors, type, unknown.intrinsicSize, (markers.values + glyphs.values).map { it.intrinsicSize }) {
        MapImages(density, markers, glyphs, measurer, unknown, type.caption, type.title, colors)
    }
}
