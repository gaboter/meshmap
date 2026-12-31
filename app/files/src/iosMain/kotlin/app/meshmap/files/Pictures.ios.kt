@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFURLRef
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.dataWithBytes
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithURL
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.CGImageSourceCreateWithURL
import platform.ImageIO.CGImageSourceGetType
import platform.ImageIO.CGImageSourceRef
import platform.ImageIO.kCGImageDestinationLossyCompressionQuality
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize

/**
 * Поворот, записанный камерой в файл, здесь не учитываем: этим читаются картинки карт, а Android кладёт их
 * на карту без поворота. Иначе у бойцов с разными телефонами одна и та же карта лежала бы по-разному.
 * Свои снимки поворачивает [makeReadableEverywhere], когда их выбрали.
 */
public actual fun loadPicture(path: String, maxSide: Int): ImageBitmap? =
    withSource(path) { it.read(maxSide, turned = false) }

public actual fun loadPicture(bytes: ByteArray, maxSide: Int): ImageBitmap? {
    if (bytes.isEmpty()) return null
    val data = CFBridgingRetain(bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) })
    val source = CGImageSourceCreateWithData(data?.let { interpretCPointer(it.rawValue) }, null)
    CFRelease(data)
    return source?.use { it.read(maxSide, turned = true) }
}

public actual fun ImageBitmap.compress(maxBytes: Int): ByteArray? {
    val image = Image.makeFromBitmap(asSkiaBitmap())
    return listOf(90, 75, 60, 40, 20).firstNotNullOfOrNull { quality ->
        image.encodeToData(EncodedImageFormat.WEBP, quality)?.bytes?.takeIf { it.size in 1..maxBytes }
    }
}

/**
 * Снимки iPhone бывают в HEIC, который старый Android не открывает, и лежат на боку с пометкой, как их повернуть.
 * Картинка станет картой всего отряда, поэтому такие сразу пересохраняем обычным JPEG. Остальные не трогаем.
 */
internal fun makeReadableEverywhere(path: Path) {
    val fresh = "$path.jpg".toPath()
    val saved = withSource(path.toString()) { source ->
        val heic = (CGImageSourceGetType(source)?.asString()).orEmpty().let { "heic" in it || "heif" in it }
        val turned = source.properties()?.number(kCGImagePropertyOrientation) ?: 1
        if (!heic && turned == 1) return@withSource false
        source.thumbnail(MAX_SIDE, turned = true)?.useImage { it.saveJpeg(fresh.toString()) }
    } ?: false
    try {
        if (saved) FileSystem.SYSTEM.atomicMove(fresh, path)
    } catch (_: IOException) {
        // Останется снимок как есть.
    }
}

/** Крупнее карта картинки всё равно не рисует. */
private const val MAX_SIDE = 4096
private const val JPEG_QUALITY = 0.85

private fun <T> withSource(path: String, block: (CGImageSourceRef) -> T): T? {
    val url = CFBridgingRetain(NSURL.fileURLWithPath(path))
    val reference: CFURLRef? = url?.let { interpretCPointer(it.rawValue) }
    val source = CGImageSourceCreateWithURL(reference, null)
    CFRelease(url)
    return source?.use(block)
}

private fun <T> CGImageSourceRef.use(block: (CGImageSourceRef) -> T): T = try {
    block(this)
} finally {
    CFRelease(this)
}

private fun <T> CGImageRef.useImage(block: (CGImageRef) -> T): T = try {
    block(this)
} finally {
    CGImageRelease(this)
}

private fun CGImageSourceRef.read(maxSide: Int, turned: Boolean): ImageBitmap? = thumbnail(maxSide, turned)?.useImage { it.toBitmap() }

/** Читает сразу уменьшенной: большая картинка целиком в память не поместится. Маленькую не увеличивает. */
private fun CGImageSourceRef.thumbnail(maxSide: Int, turned: Boolean): CGImageRef? {
    val sizes = properties() ?: return null
    val side = maxOf(sizes.number(kCGImagePropertyPixelWidth) ?: return null, sizes.number(kCGImagePropertyPixelHeight) ?: return null)
    val options = mapOf<CFStringRef?, CFTypeRef?>(
        // Готовая миниатюра внутри снимка слишком мелкая.
        kCGImageSourceCreateThumbnailFromImageAlways to kCFBooleanTrue,
        kCGImageSourceCreateThumbnailWithTransform to if (turned) kCFBooleanTrue else kCFBooleanFalse,
    )
    return withDictionary(options, kCGImageSourceThumbnailMaxPixelSize to minOf(side, maxSide)) {
        CGImageSourceCreateThumbnailAtIndex(this, 0u, it)
    }
}

private fun CGImageSourceRef.properties() = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(this, 0u, null)) as? Map<*, *>

/** Число от системы приходит то её объектом, то уже обычным числом Kotlin. */
private fun Map<*, *>.number(key: CFStringRef?): Int? = when (val value = get(key?.asString())) {
    is Number -> value.toInt()
    is NSNumber -> value.intValue
    else -> null
}

private fun CGImageRef.toBitmap(): ImageBitmap? {
    val width = CGImageGetWidth(this).toInt()
    val height = CGImageGetHeight(this).toInt()
    val bitmap = Bitmap()
    if (!bitmap.allocPixels(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB))) return null
    bitmap.erase(0)
    val pixels = bitmap.peekPixels() ?: return null
    val colors = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
    // Рисуем прямо в память картинки, без промежуточных копий.
    val canvas = CGBitmapContextCreate(
        interpretCPointer<ByteVar>(pixels.addr), width.toULong(), height.toULong(), 8u, pixels.rowBytes.toULong(), colors,
        CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big,
    )
    CGColorSpaceRelease(colors)
    if (canvas == null) return null
    CGContextDrawImage(canvas, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), this)
    CGContextRelease(canvas)
    return bitmap.setImmutable().asComposeImageBitmap()
}

private fun CGImageRef.saveJpeg(path: String): Boolean {
    val url = CFBridgingRetain(NSURL.fileURLWithPath(path))
    val type = CFBridgingRetain("public.jpeg")
    val file = CGImageDestinationCreateWithURL(url?.let { interpretCPointer(it.rawValue) }, type?.let { interpretCPointer(it.rawValue) }, 1u, null)
    CFRelease(url)
    CFRelease(type)
    if (file == null) return false
    withDictionary(emptyMap(), kCGImageDestinationLossyCompressionQuality to JPEG_QUALITY) { CGImageDestinationAddImage(file, this, it) }
    return CGImageDestinationFinalize(file).also { CFRelease(file) }
}

private fun <T> withDictionary(values: Map<CFStringRef?, CFTypeRef?>, number: Pair<CFStringRef?, Number>, block: (CFDictionaryRef?) -> T): T {
    val dictionary = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    values.forEach { (key, value) -> CFDictionarySetValue(dictionary, key, value) }
    val boxed = CFBridgingRetain(number.second)
    CFDictionarySetValue(dictionary, number.first, boxed)
    CFRelease(boxed)
    return try {
        block(dictionary)
    } finally {
        CFRelease(dictionary)
    }
}

/** Ключ системы как обычная строка. Сам ключ остаётся у неё. */
private fun CFStringRef.asString(): String? = CFBridgingRelease(CFRetain(this)) as? String
