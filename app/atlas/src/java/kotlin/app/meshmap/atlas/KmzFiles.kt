package app.meshmap.atlas

import app.meshmap.engine.Place
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Рисунки из архива складываем под своими именами: путям внутри чужого файла не верим. */
internal fun readKmz(source: File, folder: File, checkActive: () -> Unit): Kml? = ZipFile(source).use { zip ->
    val entries = zip.entries().toList().filterNot { it.isDirectory }
    val main = entries.filter { it.name.endsWith(".kml", ignoreCase = true) }.minByOrNull { it.name.count { char -> char == '/' } }
        ?: return null
    val kml = zip.getInputStream(main).use(KmlReader::read)
    val base = main.name.substringBeforeLast('/', missingDelimiterValue = "")
    var left = MAX_UNPACKED
    val unpacked = mutableMapOf<String, String?>()
    fun unpack(href: String): String? = unpacked.getOrPut(href) {
        val wanted = listOf("$base/$href".removePrefix("/"), href.removePrefix("./"))
        val entry = entries.firstOrNull { it.name in wanted } ?: return@getOrPut null
        val target = File(folder, "image-${unpacked.size}")
        zip.getInputStream(entry).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    left -= count
                    if (left < 0) throw IOException("Архив слишком большой")
                    output.write(buffer, 0, count)
                }
            }
        }
        target.path
    }
    val images = kml.drawing.images.mapNotNull { image -> unpack(image.file)?.let { image.copy(file = it) } }
    Kml(kml.name, kml.drawing.copy(images = images))
}

/** Картинка на месте в виде KMZ: его откроют и meshmap, и Google Earth. */
internal fun writeKmz(target: File, name: String, image: File, corners: List<Place>) {
    // LatLonQuad перечисляет углы против часовой стрелки от левого нижнего.
    val (topLeft, topRight, bottomRight, bottomLeft) = corners
    val quad = listOf(bottomLeft, bottomRight, topRight, topLeft).joinToString(" ") { "${it.lon},${it.lat},0" }
    val title = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val kml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">
          <Document>
            <name>$title</name>
            <GroundOverlay>
              <name>$title</name>
              <Icon><href>files/map</href></Icon>
              <gx:LatLonQuad><coordinates>$quad</coordinates></gx:LatLonQuad>
            </GroundOverlay>
          </Document>
        </kml>
    """.trimIndent()
    ZipOutputStream(target.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("doc.kml"))
        zip.write(kml.toByteArray())
        zip.putNextEntry(ZipEntry("files/map"))
        image.inputStream().use { it.copyTo(zip) }
    }
}

private const val MAX_UNPACKED = 500L * 1024 * 1024
