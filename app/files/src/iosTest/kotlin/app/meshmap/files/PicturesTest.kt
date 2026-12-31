package app.meshmap.files

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.FileSystem
import okio.SYSTEM
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

class PicturesTest {
    /** Левая половина красная, правая прозрачная. */
    private fun picture(width: Int, height: Int) = ImageBitmap(width, height).also {
        Canvas(it).drawRect(Rect(0f, 0f, width / 2f, height.toFloat()), Paint().apply { color = Color.Red })
    }

    private val ImageBitmap.sides get() = width to height

    private fun ImageBitmap.redAt(x: Int, y: Int) = toPixelMap()[x, y].let { it.red > 0.8f && it.alpha > 0.8f }

    /** Снимок, который лежит на боку: камера пометила, что его надо повернуть на четверть вправо. */
    private fun turnedPhoto(): ByteArray {
        val jpeg = assertNotNull(Image.makeFromBitmap(picture(400, 200).asSkiaBitmap()).encodeToData(EncodedImageFormat.JPEG, 95)).bytes
        val mark = "ffe10022" + "457869660000" + "4d4d002a00000008" + "0001" + "011200030000000100060000" + "00000000"
        return jpeg.copyOf(2) + mark.hexToByteArray() + jpeg.copyOfRange(2, jpeg.size)
    }

    @Test
    fun compressedPictureOpensAgainAndStaysTransparent() {
        val bytes = assertNotNull(picture(128, 128).compress(8 * 1024))
        assertTrue(bytes.size <= 8 * 1024)
        assertEquals("WEBP", bytes.decodeToString(8, 12))
        val opened = assertNotNull(loadPicture(bytes, 128))
        assertEquals(128 to 128, opened.sides)
        assertTrue(opened.redAt(10, 64))
        assertEquals(0f, opened.toPixelMap()[120, 64].alpha)
    }

    @Test
    fun bigPictureShrinksAndSmallOneDoesNotGrow() {
        val bytes = assertNotNull(Image.makeFromBitmap(picture(400, 200).asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)).bytes
        assertEquals(100 to 50, loadPicture(bytes, 100)?.sides)
        assertEquals(400 to 200, loadPicture(bytes, 4096)?.sides)
    }

    @Test
    fun notAPictureIsNotAnError() {
        assertNull(loadPicture(ByteArray(0), 100))
        assertNull(loadPicture("не картинка".encodeToByteArray(), 100))
        assertNull(loadPicture("/нет/такого/файла", 100))
    }

    @Test
    fun photoFromTheCameraStandsUpright() {
        val opened = assertNotNull(loadPicture(turnedPhoto(), 400))
        assertEquals(200 to 400, opened.sides)
        assertTrue(opened.redAt(100, 50))
    }

    /** Карту с такой пометкой Android кладёт как есть, а свои снимки перед этим выпрямляем. */
    @Test
    fun mapPictureLiesAsOnAndroidUntilItIsPicked() {
        val path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "photo.jpg"
        FileSystem.SYSTEM.write(path) { write(turnedPhoto()) }
        assertEquals(400 to 200, loadPicture(path.toString(), 400)?.sides)
        makeReadableEverywhere(path)
        val fixed = assertNotNull(loadPicture(path.toString(), 400))
        assertEquals(200 to 400, fixed.sides)
        assertTrue(fixed.redAt(100, 50))
        FileSystem.SYSTEM.delete(path)
    }
}
