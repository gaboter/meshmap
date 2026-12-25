package app.meshmap.feature.maps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Place
import app.meshmap.files.loadPicture
import app.meshmap.geo.Drawing
import app.meshmap.geo.Mercator
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * То, что ставят на карту, внутри своей рамки. Все точки в долях ширины рамки от её левого верхнего угла,
 * поэтому при движении рамки ничего не пересчитывается, как бы сложна ни была карта.
 */
@Immutable
internal class Framed(
    /** Ширина рамки к высоте. */
    val aspect: Double,
    val pictures: List<Picture>,
    val areas: List<Line> = emptyList(),
    val strokes: List<Line> = emptyList(),
    val pins: List<Label> = emptyList(),
) {
    /** [into] ставит точки картинки на место в рамке. */
    class Picture(val image: ImageBitmap, val into: Matrix)

    /** [width] в точках экрана. У зоны есть ещё и заливка. */
    class Line(val path: Path, val color: Color, val width: Float, val fill: Color = Color.Transparent)
    class Label(val at: Offset, val text: TextLayoutResult)
}

/** Одна картинка на всю рамку. */
internal fun ImageBitmap.framed(): Framed {
    val aspect = width.toDouble() / height
    val bottom = (1 / aspect).toFloat()
    return Framed(aspect, listOf(Framed.Picture(this, stretch(this, Offset.Zero, Offset(1f, 0f), Offset(0f, bottom)))))
}

/** Вся карта с картинками, линиями и подписями. Картинки читаются с диска и появляются по одной. */
@Composable
internal fun rememberFramed(drawing: Drawing, home: Placement): Framed {
    val images by produceState(emptyMap<String, ImageBitmap>(), drawing) {
        // Много больших картинок сразу в память не поместятся.
        val side = (MAX_SIDE / sqrt(drawing.images.size.coerceAtLeast(1).toFloat())).toInt()
        for (file in drawing.images.map { it.file }.distinct()) {
            withContext(Dispatchers.Default) { loadPicture(file, side) }?.let { value += file to it }
        }
    }
    val measurer = rememberTextMeasurer()
    val colors = MeshmapTheme.colors
    val style = MeshmapTheme.type.caption.copy(color = colors.text, shadow = Shadow(colors.outline, blurRadius = 4f))
    val pins = remember(drawing, home, style) {
        drawing.pins.map { Framed.Label(home.inside(it.place), measurer.measure(it.title, style)) }
    }
    return remember(drawing, home, images, pins) {
        Framed(
            aspect = home.aspect,
            pictures = drawing.images.mapNotNull { ground ->
                val (topLeft, topRight, _, bottomLeft) = ground.corners.map(home::inside)
                images[ground.file]?.let { Framed.Picture(it, stretch(it, topLeft, topRight, bottomLeft)) }
            },
            areas = drawing.areas.map { Framed.Line(home.path(it.edge, closed = true), Color(it.line.toInt()), AREA_LINE, Color(it.fill.toInt())) },
            strokes = drawing.strokes.map { Framed.Line(home.path(it.places), Color(it.color.toInt()), it.width) },
            pins = pins,
        )
    }
}

/** Рисует содержимое рамки, у которой ширина [side] пикселей, а левый верхний угол в начале координат. */
internal fun DrawScope.drawFramed(framed: Framed, side: Float, turn: Float, opacity: Float, pin: Color, outline: Color) {
    scale(side, side, pivot = Offset.Zero) {
        framed.pictures.forEach { picture ->
            withTransform({ transform(picture.into) }) { drawImage(picture.image, alpha = opacity) }
        }
        for (line in framed.areas + framed.strokes) {
            drawPath(line.path, line.fill, opacity)
            // Линии вместе с картой не толстеют.
            drawPath(line.path, line.color, opacity, Stroke(line.width.dp.toPx() / side, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    framed.pins.forEach { label ->
        val at = label.at * side
        drawCircle(outline, PIN_RADIUS.toPx() + PIN_BORDER.toPx(), at, opacity)
        drawCircle(pin, PIN_RADIUS.toPx(), at, opacity)
        // Подписи всегда ровно, даже если карту повернули.
        rotate(-turn, at) {
            drawText(label.text, topLeft = at + Offset(PIN_TEXT_GAP.toPx(), -label.text.size.height / 2f), alpha = opacity)
        }
    }
}

/** Место на земле в долях ширины этой рамки. */
internal fun Placement.inside(place: Place): Offset {
    val fromCenter = Offset(((Mercator.x(place.lon) - x) / width).toFloat(), ((Mercator.y(place.lat) - y) / width).toFloat())
    return rotate(fromCenter, -turn.toFloat()) + Offset(0.5f, (0.5 / aspect).toFloat())
}

private fun Placement.path(places: List<Place>, closed: Boolean = false) = Path().apply {
    places.map(::inside).forEachIndexed { index, at -> if (index == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) }
    if (closed) close()
}

/** Растягивает картинку между тремя её углами. */
private fun stretch(image: ImageBitmap, topLeft: Offset, topRight: Offset, bottomLeft: Offset): Matrix {
    val across = (topRight - topLeft) / image.width.toFloat()
    val down = (bottomLeft - topLeft) / image.height.toFloat()
    return Matrix().apply {
        this[0, 0] = across.x
        this[0, 1] = across.y
        this[1, 0] = down.x
        this[1, 1] = down.y
        this[3, 0] = topLeft.x
        this[3, 1] = topLeft.y
    }
}

private const val MAX_SIDE = 2_048
private const val AREA_LINE = 2f
private val PIN_RADIUS = 5.dp
private val PIN_BORDER = 2.dp
private val PIN_TEXT_GAP = 10.dp
