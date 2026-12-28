package app.meshmap.feature.markers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.meshmap.design.Caption
import app.meshmap.design.Card
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.Input
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.WideButton
import app.meshmap.design.control
import app.meshmap.design.isLandscape
import app.meshmap.files.FileKind
import app.meshmap.files.PickedFile
import app.meshmap.files.rememberFilePicker
import app.meshmap.markers.MarkerKits
import app.meshmap.markers.Wheel
import kotlin.math.roundToInt

@Composable
public fun AddMarkerScreen(
    problem: FileProblem?,
    onPicture: (PickedFile) -> Unit,
    onKit: (PickedFile) -> Unit,
    onForgetProblem: () -> Unit,
    onBack: () -> Unit,
) {
    val pickPicture = rememberFilePicker(FileKind.Picture, onPicture)
    val pickKit = rememberFilePicker(FileKind.Any, onKit)
    Screen("Добавить метку", onBack) {
        ScrollColumn {
            Card(Glyph.Picture, "Своя картинка", "PNG, JPG, WebP до 5 МБ", pickPicture)
            Card(Glyph.Wheel, "Набор меток", "Метки от игрока", pickKit)
        }
    }
    if (problem != null) {
        val (title, text) = when (problem) {
            FileProblem.TooBig -> "Изображение слишком большое" to "Нужно до 5 МБ."
            FileProblem.NotPicture -> "Изображение не открылось" to "Поддерживаются только PNG, JPG, WebP"
            FileProblem.NotKit -> "Это не набор меток" to "Нужен файл, которым поделились из meshmap."
        }
        val (another, pick) = if (problem == FileProblem.NotKit) "Выбрать другой файл" to pickKit else "Выбрать другое" to pickPicture
        Dialog(title, text, another, { onForgetProblem(); pick() }, onForgetProblem)
    }
}

/** Обрезаем картинку до квадрата и даём ей имя. */
@Composable
public fun NewMarkerScreen(picture: ImageBitmap, onAdd: (title: String, picture: ImageBitmap) -> Unit, onBack: () -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    val crop = remember(picture) { Crop(picture) }
    fun submit() {
        if (title.isNotBlank()) onAdd(title, crop.cut(MarkerKits.PICTURE_SIDE))
    }
    val name = @Composable {
        Caption("Название")
        Input(title, { title = it }, hint = "", onDone = ::submit)
    }
    val button = @Composable {
        WideButton("Добавить", ::submit, glyph = Glyph.Done, primary = true, enabled = title.isNotBlank())
    }
    if (isLandscape()) {
        Row(Modifier.fillMaxSize().background(MeshmapTheme.colors.window)) {
            CropArea(crop, Modifier.weight(1f).fillMaxHeight().safeDrawingPadding())
            Box(Modifier.weight(1f)) {
                Screen("Новая метка", onBack) {
                    ScrollColumn { name() }
                    button()
                }
            }
        }
    } else {
        Screen("Новая метка", onBack) {
            ScrollColumn {
                CropArea(crop, Modifier.fillMaxWidth().aspectRatio(1f))
                name()
            }
            button()
        }
    }
}

/** Какой квадрат вырезать. Рамка стоит на месте, под ней двигается картинка. */
@Stable
private class Crop(val picture: ImageBitmap) {
    private val shortSide = minOf(picture.width, picture.height).toFloat()

    /** Во сколько раз картинка больше, чем нужно, чтобы закрыть рамку. */
    var zoom by mutableStateOf(1f)
        private set

    /** Что стоит в середине рамки, пиксели картинки. */
    var center by mutableStateOf(Offset(picture.width / 2f, picture.height / 2f))
        private set

    /** Сторона квадрата, пиксели картинки. */
    val side: Float get() = shortSide / zoom

    /** [pan] в долях рамки. */
    fun change(pan: Offset, factor: Float) {
        zoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val half = side / 2
        val moved = center - pan * side
        center = Offset(moved.x.coerceIn(half, picture.width - half), moved.y.coerceIn(half, picture.height - half))
    }

    fun cut(size: Int): ImageBitmap {
        val result = ImageBitmap(size, size)
        val corner = center - Offset(side / 2, side / 2)
        Canvas(result).drawImageRect(
            image = picture,
            srcOffset = corner.round(),
            srcSize = IntSize(side.toInt(), side.toInt()),
            dstSize = IntSize(size, size),
            paint = Paint().apply { filterQuality = FilterQuality.High },
        )
        return result
    }

    private companion object {
        const val MAX_ZOOM = 8f
    }
}

@Composable
private fun CropArea(crop: Crop, modifier: Modifier) {
    val colors = MeshmapTheme.colors
    Canvas(
        modifier.clip(RoundedCornerShape(Radius.control)).background(colors.outside).pointerInput(crop) {
            detectTransformGestures { _, pan, zoom, _ -> crop.change(pan / (minOf(size.width, size.height) * FRAME_SHARE), zoom) }
        },
    ) {
        val side = size.minDimension * FRAME_SHARE
        val frame = Rect(center, side / 2)
        val scale = side / crop.side
        val corner = center - crop.center * scale
        drawImage(
            crop.picture,
            dstOffset = corner.round(),
            dstSize = IntSize((crop.picture.width * scale).roundToInt(), (crop.picture.height * scale).roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
        clipRect(frame.left, frame.top, frame.right, frame.bottom, ClipOp.Difference) { drawRect(colors.scrim) }
        drawRect(colors.active, frame.topLeft, frame.size, style = Stroke(2.dp.toPx()))
    }
}

private const val FRAME_SHARE = 0.92f
