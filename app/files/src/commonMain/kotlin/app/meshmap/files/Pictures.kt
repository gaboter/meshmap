package app.meshmap.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Читает картинку, уменьшая её до [maxSide] пикселей. `null`, если файл не открылся. */
public expect fun loadPicture(path: String, maxSide: Int): ImageBitmap?

public expect fun loadPicture(bytes: ByteArray, maxSide: Int): ImageBitmap?

/** Сжимает так, чтобы файл был не больше [maxBytes]. `null`, если не получилось. */
public expect fun ImageBitmap.compress(maxBytes: Int): ByteArray?

/** Миниатюра из файла. Пока читается, пусто. */
@Composable
public fun rememberPicture(path: String?, maxSide: Int): ImageBitmap? =
    produceState<ImageBitmap?>(null, path, maxSide) {
        value = path?.let { withContext(Dispatchers.Default) { loadPicture(it, maxSide) } }
    }.value
