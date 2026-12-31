package app.meshmap.map

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGColorRenderingIntent
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGDataProviderCreateWithCFData
import platform.CoreGraphics.CGDataProviderRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageCreate
import platform.CoreGraphics.CGImageRelease
import platform.UIKit.UIImage
import platform.UIKit.UIImageOrientation

private const val BYTES_PER_PIXEL = 4

/** Та же картинка для карты. [density]: пикселей в точке экрана, с ней картинка на карте того же размера, что и в Compose. */
@OptIn(ExperimentalForeignApi::class)
internal fun ImageBitmap.toUIImage(density: Float): UIImage? {
    val row = width * BYTES_PER_PIXEL
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB)
    val pixels = asSkiaBitmap().readPixels(info, row)?.takeIf { it.isNotEmpty() } ?: return null
    val data = pixels.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), pixels.size.convert()) }
    val provider = CGDataProviderCreateWithCFData(data)
    // MapLibre разбирает картинки в этих же цветах, поэтому они не меняются.
    val colors = CGColorSpaceCreateDeviceRGB()
    val image = CGImageCreate(
        width = width.convert(),
        height = height.convert(),
        bitsPerComponent = 8u,
        bitsPerPixel = 32u,
        bytesPerRow = row.convert(),
        space = colors,
        bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value,
        provider = provider,
        decode = null,
        shouldInterpolate = false,
        intent = CGColorRenderingIntent.kCGRenderingIntentDefault,
    )
    val result = image?.let { UIImage.imageWithCGImage(it, density.toDouble(), UIImageOrientation.UIImageOrientationUp) }
    CGImageRelease(image)
    CGColorSpaceRelease(colors)
    CGDataProviderRelease(provider)
    data?.let(::CFRelease)
    return result
}
