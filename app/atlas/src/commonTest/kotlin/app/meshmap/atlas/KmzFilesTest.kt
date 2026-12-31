package app.meshmap.atlas

import app.meshmap.engine.Place
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import okio.Buffer
import okio.Path.Companion.toPath

class KmzFilesTest {
    private val folder = temporaryFolder()

    @AfterTest
    fun cleanUp() = folder.remove()

    @Test
    fun `picture comes back from the archive`() {
        val picture = ByteArray(200_000) { (it * 31 % 251).toByte() }
        val image = (folder / "image").apply { put(picture) }
        val corners = listOf(Place(60.2, 30.0), Place(60.2, 30.4), Place(60.0, 30.4), Place(60.0, 30.0))
        writeKmz(folder / "a.kmz", "Озеро & <лес>", image, corners)

        val kml = assertNotNull(readKmz(folder / "a.kmz", folder) {})
        assertEquals("Озеро & <лес>", kml.name)
        val read = kml.drawing.images.single()
        assertEquals(corners, read.corners)
        assertContentEquals(picture, read.file.toPath().bytes())
    }

    @Test
    fun `pictures are found next to the main file and never leave the folder`() {
        fun overlay(href: String) =
            "<GroundOverlay><Icon><href>$href</href></Icon><LatLonBox><north>1</north><south>0</south><east>1</east><west>0</west></LatLonBox></GroundOverlay>"
        val main = "<kml><Document>${overlay("img/a.png")}${overlay("./img/a.png")}${overlay("../../b.png")}${overlay("нет.png")}</Document></kml>"
        val content = mapOf("map/deep/other.kml" to "<kml/>", "map/doc.kml" to main, "map/img/a.png" to "картинка", "../../b.png" to "чужое")
        writeZip(folder / "a.kmz", content.mapValues { (_, text) -> { Buffer().writeUtf8(text) } })
        val found = assertNotNull(readKmz(folder / "a.kmz", folder) {}).drawing.images.map { it.file.toPath() }
        assertEquals("картинка", found.first().text())
        assertEquals(setOf(folder), found.map { it.parent }.toSet())
    }
}
