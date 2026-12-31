package app.meshmap.atlas

import app.meshmap.engine.Place
import okio.Buffer
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Source
import okio.openZip
import okio.use

/** Рисунки из архива складываем под своими именами: путям внутри чужого файла не верим. */
internal fun readKmz(source: Path, folder: Path, checkActive: () -> Unit): Kml? = files.openZip(source).use { zip ->
    val top = "/".toPath()
    val main = zip.listRecursively(top)
        .filter { it.name.endsWith(".kml", ignoreCase = true) && zip.metadata(it).isRegularFile }
        // Главный лежит выше всех и обычно назван так.
        .minWithOrNull(compareBy({ it.segments.size }, { !it.name.equals("doc.kml", ignoreCase = true) }))
        ?: return null
    val kml = zip.read(main) { KmlReader.read(this) }
    val base = main.parent ?: top
    var left = MAX_UNPACKED
    val unpacked = mutableMapOf<String, String?>()
    fun unpack(href: String): String? = unpacked.getOrPut(href) {
        val entry = listOf(base / href, top / href).firstOrNull { zip.metadataOrNull(it)?.isRegularFile == true } ?: return@getOrPut null
        val target = folder / "image-${unpacked.size}"
        zip.read(entry) {
            files.write(target) {
                while (true) {
                    checkActive()
                    val count = this@read.read(buffer, CHUNK)
                    if (count < 0) break
                    left -= count
                    if (left < 0) throw IOException("Архив слишком большой")
                    emitCompleteSegments()
                }
            }
        }
        target.toString()
    }
    val images = kml.drawing.images.mapNotNull { image -> unpack(image.file)?.let { image.copy(file = it) } }
    Kml(kml.name, kml.drawing.copy(images = images))
}

/** Картинка на месте в виде KMZ: его откроют и meshmap, и Google Earth. */
internal fun writeKmz(target: Path, name: String, image: Path, corners: List<Place>) {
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
    writeZip(target, mapOf("doc.kml" to { Buffer().writeUtf8(kml) }, "files/map" to { files.source(image) }))
}

/** Пишет архив с такими файлами внутри. Содержимое могут попросить дважды. */
internal expect fun writeZip(target: Path, entries: Map<String, () -> Source>)

private const val CHUNK = 64L * 1024
private const val MAX_UNPACKED = 500L * 1024 * 1024
