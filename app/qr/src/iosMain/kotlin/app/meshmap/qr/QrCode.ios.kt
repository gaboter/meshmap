@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.qr

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.ColorType
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceGray
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGBitmapByteOrder32Little
import platform.CoreImage.CIContext
import platform.CoreImage.CIDetector
import platform.CoreImage.CIDetectorAccuracy
import platform.CoreImage.CIDetectorAccuracyHigh
import platform.CoreImage.CIDetectorTypeQRCode
import platform.CoreImage.CIFilter
import platform.CoreImage.CIImage
import platform.CoreImage.CIQRCodeFeature
import platform.CoreImage.createCGImage
import platform.CoreImage.filterWithName
import platform.CoreImage.kCIContextUseSoftwareRenderer
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.setValue
import platform.Vision.VNBarcodeObservation
import platform.Vision.VNBarcodeSymbologyQR
import platform.Vision.VNDetectBarcodesRequest
import platform.Vision.VNImageRequestHandler

internal actual fun encodeQr(text: String): QrMatrix {
    val filter = checkNotNull(CIFilter.filterWithName("CIQRCodeGenerator"))
    @Suppress("CAST_NEVER_SUCCEEDS")
    filter.setValue((text as NSString).dataUsingEncoding(NSUTF8StringEncoding), forKey = "inputMessage")
    filter.setValue("M", forKey = "inputCorrectionLevel")
    val picture = checkNotNull(filter.outputImage) { "Текст не помещается в код" }
    // Одна клетка кода здесь ровно один пиксель.
    val side = picture.extent.useContents { size.width.toInt() }
    // Без видеоядра, чтобы код рисовался и в фоне. Где так нельзя, система выберет сама.
    val image = listOf(mapOf<Any?, Any?>(kCIContextUseSoftwareRenderer to true), emptyMap()).firstNotNullOfOrNull {
        CIContext.contextWithOptions(it).createCGImage(picture, fromRect = picture.extent)
    }
    checkNotNull(image) { "Код не нарисовался" }
    val shades = ByteArray(side * side)
    shades.usePinned {
        val gray = CGColorSpaceCreateDeviceGray()
        val canvas = CGBitmapContextCreate(
            it.addressOf(0), side.toULong(), side.toULong(), 8u, side.toULong(), gray, CGImageAlphaInfo.kCGImageAlphaNone.value,
        )
        CGContextDrawImage(canvas, CGRectMake(0.0, 0.0, side.toDouble(), side.toDouble()), image)
        CGContextRelease(canvas)
        CGColorSpaceRelease(gray)
    }
    CGImageRelease(image)
    return cropToCode(side) { x, y -> shades[y * side + x] >= 0 }
}

/** Система добавляет вокруг кода белые поля, а у нас их рисует экран. Три угла кода всегда чёрные, по ним и режем. */
internal fun cropToCode(side: Int, isDark: (x: Int, y: Int) -> Boolean): QrMatrix {
    val rows = (0 until side).filter { y -> (0 until side).any { x -> isDark(x, y) } }
    val columns = (0 until side).filter { x -> (0 until side).any { y -> isDark(x, y) } }
    val size = rows.last() - rows.first() + 1
    return QrMatrix(size, BooleanArray(size * size) { isDark(columns.first() + it % size, rows.first() + it / size) })
}

internal actual fun decodeQr(picture: ImageBitmap): String? {
    val image = picture.toCGImage() ?: return null
    return try {
        // Первый способ быстрее, второй лучше видит мелкий и перекошенный код.
        detect(image) ?: recognize(image)
    } finally {
        CGImageRelease(image)
    }
}

private fun detect(image: CGImageRef): String? =
    CIDetector.detectorOfType(CIDetectorTypeQRCode, context = null, options = mapOf(CIDetectorAccuracy to CIDetectorAccuracyHigh))
        ?.featuresInImage(CIImage.imageWithCGImage(image))
        ?.firstNotNullOfOrNull { (it as? CIQRCodeFeature)?.messageString }

private fun recognize(image: CGImageRef): String? {
    val request = VNDetectBarcodesRequest().apply { symbologies = listOf(VNBarcodeSymbologyQR) }
    VNImageRequestHandler(cGImage = image, options = emptyMap<Any?, Any?>()).performRequests(listOf(request), error = null)
    return request.results?.firstNotNullOfOrNull { (it as? VNBarcodeObservation)?.payloadStringValue }
}

private fun ImageBitmap.toCGImage(): CGImageRef? {
    val pixels = asSkiaBitmap().peekPixels() ?: return null
    val order = when (pixels.info.colorType) {
        ColorType.RGBA_8888 -> CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
        ColorType.BGRA_8888 -> CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value or kCGBitmapByteOrder32Little
        else -> return null
    }
    val colors = CGColorSpaceCreateDeviceRGB()
    val canvas = CGBitmapContextCreate(
        interpretCPointer<ByteVar>(pixels.addr), width.toULong(), height.toULong(), 8u, pixels.rowBytes.toULong(), colors, order,
    )
    CGColorSpaceRelease(colors)
    return canvas?.let { CGBitmapContextCreateImage(it).also { _ -> CGContextRelease(it) } }
}
