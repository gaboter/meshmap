package app.meshmap.qr

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QrDecoderTest {
    private val link = "https://example.org/#" + "aZ09-_".repeat(30)

    /** Снимок экрана телефона: тёмная страница, на ней белая плашка с кодом. */
    private fun screenshot(cell: Float, code: QrMatrix?): ImageBitmap {
        val picture = ImageBitmap(1080, 2400)
        val canvas = Canvas(picture)
        fun fill(color: Color, x: Float, y: Float, side: Size) = canvas.drawRect(Rect(Offset(x, y), side), Paint().apply { this.color = color })
        fill(Color(0xFF121414), 0f, 0f, Size(1080f, 2400f))
        if (code == null) return picture
        val side = cell * code.size
        fill(Color.White, 100f, 700f, Size(side + 8 * cell, side + 8 * cell))
        for (y in 0 until code.size) for (x in 0 until code.size) {
            if (code[x, y]) fill(Color.Black, 100 + cell * (x + 4), 700 + cell * (y + 4), Size(cell, cell))
        }
        return picture
    }

    @Test
    fun readsTheCodeFromAScreenshot() {
        for (cell in listOf(3f, 6f, 10f)) assertEquals(link, decodeQr(screenshot(cell, encodeQr(link))), "клетка $cell")
    }

    @Test
    fun picturesWithoutACodeAreNotAnError() {
        assertNull(decodeQr(screenshot(1f, code = null)))
    }

    @Test
    fun codeHasNoMargins() {
        val code = encodeQr(link)
        assertEquals(1, code.size % 4)
        val last = code.size - 1
        for ((x, y) in listOf(0 to 0, last to 0, 0 to last)) assertEquals(true, code[x, y], "угол $x, $y")
    }
}
