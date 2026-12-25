package app.meshmap.qr

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.floor

/** Клетки кода: `true` значит чёрная. */
public class QrMatrix(public val size: Int, private val dark: BooleanArray) {
    public operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]
}

internal expect fun encodeQr(text: String): QrMatrix

/** Текст кода на снимке. `null`, если кода на нём не видно. */
internal expect fun decodeQr(picture: ImageBitmap): String?

@Composable
public fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { encodeQr(text) }
    Canvas(modifier) {
        // Целые пиксели, чтобы между клетками не было щелей.
        val cell = floor(size.minDimension / matrix.size)
        val start = Offset(floor((size.width - cell * matrix.size) / 2), floor((size.height - cell * matrix.size) / 2))
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) drawRect(Color.Black, start + Offset(x * cell, y * cell), Size(cell, cell))
            }
        }
    }
}
