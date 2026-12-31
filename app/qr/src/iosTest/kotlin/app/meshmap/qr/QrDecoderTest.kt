package app.meshmap.qr

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Рисует код система только внутри приложения, поэтому здесь он готовый. Рисование проверяет обход экранов. */
class QrDecoderTest {
    @Test
    fun readsTheCodeFromAPicture() = assertEquals("meshmap", decodeQr(picture(CODE.lines())))

    @Test
    fun picturesWithoutACodeAreNotAnError() = assertNull(decodeQr(picture(emptyList())))

    private fun picture(code: List<String>): ImageBitmap {
        val side = 400
        val picture = ImageBitmap(side, side)
        val canvas = Canvas(picture)
        fun fill(color: Color, at: Offset, size: Float) =
            canvas.drawRect(at.x, at.y, at.x + size, at.y + size, Paint().also { it.color = color })
        fill(Color.White, Offset.Zero, side.toFloat())
        code.forEachIndexed { y, row ->
            row.forEachIndexed { x, cell -> if (cell == '#') fill(Color.Black, Offset(MARGIN + x * CELL, MARGIN + y * CELL), CELL) }
        }
        return picture
    }

    private companion object {
        const val MARGIN = 60f
        const val CELL = 10f
        val CODE = """
            #######.#...#.#######
            #.....#..###..#.....#
            #.###.#..##...#.###.#
            #.###.#.#.#.#.#.###.#
            #.###.#.#...#.#.###.#
            #.....#.####..#.....#
            #######.#.#.#.#######
            ........##.##........
            #...#.######.#####..#
            #...##.###.##....###.
            #####.#....#..###..#.
            .##..#.#.....####..#.
            .###..####..###..#...
            ........##..#####.##.
            #######.#.#.##..#.##.
            #.....#..####...#..##
            #.###.#.####..#.....#
            #.###.#..####...#..##
            #.###.#...##..#.##...
            #.....#...#..##.#....
            #######.###.#####...#
        """.trimIndent()
    }
}
