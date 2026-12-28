package app.meshmap.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.meshmap.server.ServerQuality
import app.meshmap.server.ServerStatus
import app.meshmap.server.ServerStatus.Phase
import kotlinx.coroutines.delay

/** Столько первая попытка считается обычным ожиданием, а не бедой. */
private const val CONNECTING_MS = 30_000L

/** Столько стрелка горит после каждой отправки и каждого приёма. */
private const val LIT_MS = 300L

private const val WIDTH = 38f
private const val HEIGHT = 24f

/** Первые секунды после подключения: ответа ещё нет, но и беды нет. */
public fun ServerStatus.isConnecting(now: Long): Boolean = phase == Phase.Connecting && now - since < CONNECTING_MS

/** С какого времени сервер молчит. */
public val ServerStatus.silentSince: Long get() = if (phase == Phase.Online) receivedAt ?: since else since

/** Одно-два слова справа от имени сервера. */
private fun ServerStatus.short(now: Long): String = when {
    isConnecting(now) -> "соединяемся"
    quality(now) == ServerQuality.None -> "нет связи"
    else -> "на связи"
}

/** Зелёный: связь хорошая, жёлтый: слабая, красный: пропала. */
@Composable
public fun ServerStatus.color(now: Long): Color {
    val colors = MeshmapTheme.colors
    return when (quality(now)) {
        ServerQuality.Good -> colors.good
        ServerQuality.Weak -> colors.medium
        ServerQuality.None -> if (isConnecting(now)) colors.textSecondary else colors.enemy
    }
}

/** Сервер отряда и обмен с ним: стрелка вверх загорается, когда телефон отправил, вниз, когда принял. */
@Composable
public fun ServerIcon(status: ServerStatus, now: Long, modifier: Modifier = Modifier) {
    val color = status.color(now)
    val lost = status.quality(now) == ServerQuality.None && !status.isConnecting(now)
    val sending = isLit(status.sentAt)
    val receiving = isLit(status.receivedAt)
    val shapes = remember { ServerShapes() }
    Canvas(modifier.size(width = WIDTH.dp, height = HEIGHT.dp)) {
        fun draw(path: Path, alpha: Float = 1f) =
            drawPath(path, color, alpha, Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        scale(size.width / WIDTH, size.height / HEIGHT, pivot = Offset.Zero) {
            draw(shapes.rack)
            if (lost) {
                draw(shapes.cross)
            } else {
                draw(shapes.up, if (sending) 1f else 0.3f)
                draw(shapes.down, if (receiving) 1f else 0.3f)
            }
        }
    }
}

private class ServerShapes {
    val rack = path(
        "M4 4H18C19.1 4 20 4.9 20 6V9C20 10.1 19.1 11 18 11H4C2.9 11 2 10.1 2 9V6C2 4.9 2.9 4 4 4Z" +
            "M4 13H18C19.1 13 20 13.9 20 15V18C20 19.1 19.1 20 18 20H4C2.9 20 2 19.1 2 18V15C2 13.9 2.9 13 4 13Z" +
            "M6 7.5H6.01M6 16.5H6.01M10 7.5H12M10 16.5H12",
    )
    val up = path("M31 7L28 4L25 7M28 4V11")
    val down = path("M37 17L34 20L31 17M34 20V13")
    val cross = path("M29 9L35 15M35 9L29 15")

    private fun path(data: String) = PathParser().parsePathString(data).toPath()
}

/** Горит недолго после каждой смены [at]. То, что было до появления на экране, не считается. */
@Composable
private fun isLit(at: Long?): Boolean {
    var lit by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(at) }
    LaunchedEffect(at) {
        if (at != seen) {
            seen = at
            lit = true
            delay(LIT_MS)
            lit = false
        }
    }
    return lit
}

/** Строка сервера: имя, связь и значок. Без связи здесь же можно подключиться ещё раз, это [onRetry]. */
@Composable
public fun ServerRow(
    name: String,
    status: ServerStatus,
    now: Long,
    modifier: Modifier = Modifier,
    minHeight: Dp = Size.touch,
    onRetry: (() -> Unit)? = null,
) {
    val colors = MeshmapTheme.colors
    val lost = status.quality(now) == ServerQuality.None && !status.isConnecting(now)
    Row(
        modifier.fillMaxWidth().raised().heightIn(min = minHeight)
            .padding(horizontal = 14.dp, vertical = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(name, Modifier.weight(1f), MeshmapTheme.type.strong)
        Label(status.short(now), style = MeshmapTheme.type.strong, color = if (lost) colors.enemy else colors.text)
        ServerIcon(status, now)
        if (lost && onRetry != null) RetryButton(status.trying, onRetry)
    }
}

/** Пока идёт попытка, на месте кнопки крутится стрелка. */
@Composable
private fun RetryButton(trying: Boolean, onRetry: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(Radius.control)).clickable(enabled = !trying, onClickLabel = "Подключиться ещё раз", onClick = onRetry),
        Alignment.Center,
    ) {
        if (trying) Spinner() else Icon(Glyph.Refresh)
    }
}
