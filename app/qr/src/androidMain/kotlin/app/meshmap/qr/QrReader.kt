package app.meshmap.qr

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** Ищет QR в каждом кадре. */
internal class QrReader(private val onCode: (String) -> Unit) : ImageAnalysis.Analyzer {

    private val reader = newQrReader()
    private var frame = ByteArray(0)

    override fun analyze(image: ImageProxy) = image.use {
        val plane = image.planes[0]
        val size = plane.buffer.remaining()
        if (frame.size != size) frame = ByteArray(size)
        plane.buffer.get(frame)
        // Последняя строка кадра бывает короче остальных, поэтому высоту считаем по байтам.
        val height = if (size >= plane.rowStride * image.height) image.height else image.height - 1
        val source = PlanarYUVLuminanceSource(frame, plane.rowStride, height, 0, 0, image.width, height, false)
        try {
            onCode(reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text)
        } catch (_: NotFoundException) {
            // В этом кадре кода нет, это обычное дело.
        } finally {
            reader.reset()
        }
    }
}
