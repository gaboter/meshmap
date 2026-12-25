package app.meshmap.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

public actual fun loadPicture(path: String, maxSide: Int): ImageBitmap? =
    load(maxSide) { BitmapFactory.decodeFile(path, it) }

public actual fun loadPicture(bytes: ByteArray, maxSide: Int): ImageBitmap? =
    load(maxSide) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }

/** Сначала узнаём размер, потом читаем сразу уменьшенной: большая картинка целиком в память не поместится. */
private fun load(maxSide: Int, decode: (BitmapFactory.Options) -> Bitmap?): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    decode(options)
    val side = maxOf(options.outWidth, options.outHeight)
    if (side <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (side / options.inSampleSize > maxSide) options.inSampleSize *= 2
    return try {
        decode(options)?.asImageBitmap()
    } catch (_: OutOfMemoryError) {
        null
    }
}

public actual fun ImageBitmap.compress(maxBytes: Int): ByteArray? {
    @Suppress("DEPRECATION") // Новое имя появилось только в Android 11.
    val format = Bitmap.CompressFormat.WEBP
    return listOf(90, 75, 60, 40, 20).firstNotNullOfOrNull { quality ->
        val out = ByteArrayOutputStream()
        asAndroidBitmap().compress(format, quality, out)
        out.toByteArray().takeIf { it.size in 1..maxBytes }
    }
}
