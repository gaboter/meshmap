package app.meshmap.qr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.meshmap.design.Glyph
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.WideButton
import app.meshmap.design.isLandscape
import app.meshmap.design.panel
import app.meshmap.files.FileKind
import app.meshmap.files.PickedFile
import app.meshmap.files.loadPicture
import app.meshmap.files.readAll
import app.meshmap.files.rememberFilePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Камера на весь экран, рамка для кода и панель с [hint]: что навести или что не так с кодом. Код можно взять и со снимка в галерее. */
@Composable
public fun CodeScanner(onCode: (String) -> Unit, onBack: () -> Unit, hint: @Composable () -> Unit) {
    val camera = rememberCameraAccess()
    LaunchedEffect(Unit) { if (!camera.granted) camera.request() }
    var noCode by remember { mutableStateOf(false) }
    val gallery = rememberCodeFromGallery { code ->
        noCode = code == null
        code?.let(onCode)
    }

    val frame = @Composable { place: Modifier ->
        Box(place, Alignment.Center) {
            if (camera.granted) Viewfinder(Modifier.padding(Space.l).sizeIn(maxWidth = FRAME, maxHeight = FRAME).aspectRatio(1f))
        }
    }
    val message = @Composable {
        when {
            noCode -> {
                Label("На снимке нет кода", style = MeshmapTheme.type.title, color = MeshmapTheme.colors.enemy)
                Label("Выберите снимок, на котором код виден целиком", color = MeshmapTheme.colors.textSecondary, maxLines = 3)
            }
            camera.granted -> hint()
            else -> Label("Нет доступа к камере", style = MeshmapTheme.type.title, maxLines = 2)
        }
    }
    val buttons = @Composable {
        if (!camera.granted) WideButton("Разрешить", camera.request, primary = true)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            WideButton("Галерея", gallery, Modifier.weight(1f), Glyph.Picture)
            WideButton("Отмена", onBack, Modifier.weight(1f), Glyph.Close)
        }
    }

    Box(Modifier.fillMaxSize().background(MeshmapTheme.colors.raised)) {
        if (camera.granted) QrScanner({ noCode = false; onCode(it) }, Modifier.fillMaxSize())
        if (isLandscape()) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                frame(Modifier.weight(1f).fillMaxHeight())
                Column(
                    Modifier.padding(Space.m).width(Size.sheet).fillMaxHeight().panel().padding(Space.l),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    message()
                    Spacer(Modifier.weight(1f))
                    buttons()
                }
            }
        } else {
            Column {
                frame(Modifier.weight(1f).fillMaxWidth())
                Column(
                    Modifier.fillMaxWidth().panel(RoundedCornerShape(topStart = Radius.panel, topEnd = Radius.panel))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = Space.l, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    message()
                    Spacer(Modifier.height(Space.s))
                    buttons()
                }
            }
        }
    }
}

/** Открывает галерею и читает код с выбранного снимка. [onRead] получает `null`, если кода на нём нет. */
@Composable
private fun rememberCodeFromGallery(onRead: (String?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(onRead)
    return rememberFilePicker(FileKind.Photo) { file ->
        scope.launch { current(withContext(Dispatchers.Default) { codeIn(file) }) }
    }
}

private fun codeIn(file: PickedFile): String? =
    // Источник снимка чужой: он может и не открыться.
    runCatching { file.readAll(MAX_PHOTO_BYTES) }.getOrNull()?.let { loadPicture(it, MAX_PHOTO_SIDE) }?.let(::decodeQr)

private const val MAX_PHOTO_BYTES = 40 * 1024 * 1024

/** Снимок экрана читаем без уменьшения: код на нём бывает мелким. */
private const val MAX_PHOTO_SIDE = 4096

/** Сторона рамки, в которую ловят код. */
private val FRAME = 300.dp

/** Четыре белых уголка. */
@Composable
private fun Viewfinder(modifier: Modifier) {
    Canvas(modifier) {
        val arm = 60.dp.toPx()
        val stroke = Stroke(6.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.cornerPathEffect(12.dp.toPx()))
        for (right in listOf(false, true)) {
            for (bottom in listOf(false, true)) {
                val x = if (right) size.width else 0f
                val y = if (bottom) size.height else 0f
                val corner = Path().apply {
                    moveTo(if (right) x - arm else arm, y)
                    lineTo(x, y)
                    lineTo(x, if (bottom) y - arm else arm)
                }
                drawPath(corner, Color.White, style = stroke)
            }
        }
    }
}
