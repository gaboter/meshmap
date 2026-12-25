package app.meshmap.files

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** На компьютере экраны только рисуются, выбирать файлы не нужно. */
@Composable
public actual fun rememberFilePicker(kind: FileKind, onPicked: (PickedFile) -> Unit): () -> Unit = {}

@Composable
public actual fun rememberFileSharer(): (path: String) -> Unit = {}

@Composable
public actual fun rememberTextSharer(): (text: String) -> Unit = {}

public actual fun loadPicture(path: String, maxSide: Int): ImageBitmap? =
    File(path).takeIf { it.isFile }?.let { loadPicture(it.readBytes(), maxSide) }

public actual fun loadPicture(bytes: ByteArray, maxSide: Int): ImageBitmap? =
    try {
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    } catch (_: IllegalArgumentException) {
        null
    }

public actual fun ImageBitmap.compress(maxBytes: Int): ByteArray? =
    listOf(90, 75, 60, 40, 20).firstNotNullOfOrNull { quality ->
        Image.makeFromBitmap(asSkiaBitmap()).encodeToData(EncodedImageFormat.WEBP, quality)?.bytes?.takeIf { it.size <= maxBytes }
    }
