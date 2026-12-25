package app.meshmap.qr

import androidx.compose.ui.graphics.ImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/** Ищет только QR. Интернет и сервисы Google не нужны. */
internal fun newQrReader() = MultiFormatReader().apply {
    setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
}

internal actual fun decodeQr(picture: ImageBitmap): String? {
    val pixels = IntArray(picture.width * picture.height).also(picture::readPixels)
    val source = RGBLuminanceSource(picture.width, picture.height, pixels)
    // Первый способ лучше для фотографий с тенями, второй для мелкого кода на ровном снимке экрана.
    return listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source)).firstNotNullOfOrNull { binarizer ->
        try {
            newQrReader().decodeWithState(BinaryBitmap(binarizer)).text
        } catch (_: NotFoundException) {
            null
        }
    }
}
