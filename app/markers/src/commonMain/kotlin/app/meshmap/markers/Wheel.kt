package app.meshmap.markers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Sign
import app.meshmap.design.panel
import app.meshmap.design.title
import app.meshmap.engine.Marker
import app.meshmap.files.loadPicture
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Самый большой размер колеса. Меньшее рисуется в тех же пропорциях. */
public val WHEEL_DIAMETER: Dp = 320.dp

private val GAP = 4.dp
private val CORNER = 6.dp

public val Choice.title: String
    get() = when (this) {
        is Choice.Common -> kind.title
        is Choice.Own -> title
    }

/** Свои рисунки, готовые к показу, по имени метки. */
public fun MarkerKits.pictures(): Flow<Map<String, ImageBitmap>> = kit
    .map { it.own.map(Choice.Own::id) }
    .distinctUntilChanged()
    .map { all -> all.mapNotNull { id -> picture(id)?.let { loadPicture(it, MarkerKits.PICTURE_SIDE) }?.let { id to it } }.toMap() }
    .flowOn(Dispatchers.Default)

@Composable
public fun ChoiceIcon(choice: Choice, pictures: Map<String, ImageBitmap>, size: Dp, modifier: Modifier = Modifier) {
    when (choice) {
        is Choice.Common -> Icon(Sign.of(choice.kind), size, modifier)
        is Choice.Own -> OwnIcon(pictures[choice.id], size, modifier)
    }
}

/** Свой рисунок. Пока его нет, на его месте общий значок. */
@Composable
public fun OwnIcon(picture: ImageBitmap?, size: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(4.dp)
    Box(modifier.size(size).padding(size / 12).clip(shape).background(MeshmapTheme.colors.raised), Alignment.Center) {
        if (picture == null) Icon(Glyph.Marker, size * 0.6f) else Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Где какой сегмент. Первый сверху, дальше по часовой стрелке. */
public class WheelGeometry internal constructor(public val count: Int, private val radius: Float, density: Density) {
    private val step = 360f / count
    private val hole = radius * 0.3f
    private val corner = with(density) { CORNER.toPx() }
    private val inset = with(density) { GAP.toPx() } + corner
    internal val center = Offset(radius, radius)

    /** Середина значка с подписью относительно середины колеса. */
    internal fun signAt(index: Int): Offset = (index * step - 90).toDouble().let { angle ->
        Offset(cos(angle * PI / 180).toFloat(), sin(angle * PI / 180).toFloat()) * (radius * 0.7f)
    }

    /** Нажимается весь сегмент, до самых краёв. */
    public fun indexAt(point: Offset): Int? {
        val from = point - center
        if (from.getDistance() !in hole..radius) return null
        val angle = atan2(from.y, from.x) * 180 / PI + 90 + step / 2
        return (angle.mod(360.0) / step).toInt()
    }

    /** Сегмент чуть меньше своего места: зазор между соседями и место под скругление. */
    internal fun sector(index: Int): Path {
        val outer = radius - corner
        val inner = hole + corner
        val middle = index * step - 90
        fun half(radius: Float) = step / 2 - (inset / radius * 180 / PI).toFloat()
        return Path().apply {
            arcTo(Rect(center, outer), middle - half(outer), half(outer) * 2, forceMoveTo = true)
            arcTo(Rect(center, inner), middle + half(inner), -half(inner) * 2, forceMoveTo = false)
            close()
        }
    }

    /** Обводка того же цвета скругляет углы. */
    internal val rounding = Stroke(corner * 2, join = StrokeJoin.Round)

    /** Выглядывает из-под неё тонкой линией. */
    internal val edge = Stroke(corner * 2 + with(density) { 2.dp.toPx() }, join = StrokeJoin.Round)
}

@Composable
public fun rememberWheelGeometry(count: Int, diameter: Dp): WheelGeometry {
    val density = LocalDensity.current
    return remember(count, diameter, density) { WheelGeometry(count, with(density) { diameter.toPx() } / 2, density) }
}

/** Само колесо. [outlined] обведён. У [lifted] видно только место: метка оттуда сейчас под пальцем. */
@Composable
public fun Wheel(
    choices: List<Choice>,
    pictures: Map<String, ImageBitmap>,
    geometry: WheelGeometry,
    diameter: Dp,
    modifier: Modifier = Modifier,
    color: Color = MeshmapTheme.colors.panel,
    outlined: Int? = null,
    lifted: Int? = null,
) {
    val colors = MeshmapTheme.colors
    val scale = diameter / WHEEL_DIAMETER
    Box(modifier.size(diameter)) {
        // Прозрачность общая: иначе обводка и заливка сложатся и углы станут темнее.
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = color.alpha }) {
            choices.indices.filter { it != lifted }.forEach { index ->
                val sector = geometry.sector(index)
                drawPath(sector, colors.edge, style = geometry.edge)
                drawPath(sector, color.copy(alpha = 1f))
                drawPath(sector, color.copy(alpha = 1f), style = geometry.rounding)
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
            lifted?.let {
                val (color, width) = if (it == outlined) colors.active to 2.dp else colors.textMuted to 1.5.dp
                drawPath(geometry.sector(it), color, style = Stroke(width.toPx(), pathEffect = dashes))
            }
            outlined?.takeIf { it in choices.indices && it != lifted }?.let {
                drawPath(geometry.sector(it), colors.active, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
            }
        }
        choices.forEachIndexed { index, choice ->
            if (index == lifted) return@forEachIndexed
            Column(
                Modifier.align(Alignment.Center).width(104.dp * scale).offset { geometry.signAt(index).round() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ChoiceIcon(choice, pictures, 44.dp * scale)
                Label(choice.title, style = MeshmapTheme.type.caption, align = TextAlign.Center)
            }
        }
    }
}
