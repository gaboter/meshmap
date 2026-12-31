package app.meshmap.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHubReleaseTest {

    @Test
    fun `Версии сравниваются числами`() {
        assertTrue(isNewer("0.10.0", than = "0.9.0"))
        assertTrue(isNewer("1.0", than = "0.9.9"))
        assertTrue(isNewer("0.2.1", than = "0.2"))
        assertFalse(isNewer("0.2.0", than = "0.2"))
        assertFalse(isNewer("0.2.0", than = "0.10.0"))
    }

    @Test
    fun `Новая версия читается вместе с размером и суммой`() {
        val found = readRelease(release("v0.3.0", digest = "\"sha256:${"AB".repeat(32)}\""), installed = "0.2.0", kind = "apk")
        assertEquals(Checked.Found(Release("0.3.0", "https://example.test/meshmap-0.3.0.apk", 10, "ab".repeat(32))), found)
    }

    @Test
    fun `Без суммы или с незнакомой суммой версия всё равно находится`() {
        for (digest in listOf("null", "\"sha512:00\"")) {
            val found = readRelease(release("v0.3.0", digest = digest), installed = "0.2.0", kind = "apk") as Checked.Found
            assertNull(found.release.sha256)
        }
    }

    @Test
    fun `Старая и выпущенная не для Android версия не предлагаются`() {
        assertEquals(Checked.Latest, readRelease(release("v0.2.0"), installed = "0.2.0", kind = "apk"))
        assertEquals(Checked.Latest, readRelease(release("v0.1.9"), installed = "0.2.0", kind = "apk"))
        assertEquals(Checked.Latest, readRelease(release("v0.3.0", file = "meshmap-server.exe"), installed = "0.2.0", kind = "apk"))
        assertEquals(Checked.Latest, readRelease("""{"tag_name":"v0.3.0"}""", installed = "0.2.0", kind = "apk"))
    }

    @Test
    fun `На iPhone предлагается только выпуск с файлом для него`() {
        assertEquals(Checked.Latest, readRelease(release("v0.3.0"), installed = "0.2.0", kind = "ipa"))
        val found = readRelease(release("v0.3.0", file = "meshmap-0.3.0.ipa"), installed = "0.2.0", kind = "ipa")
        assertEquals("0.3.0", (found as Checked.Found).release.version)
    }

    @Test
    fun `Непонятный ответ и адрес без шифрования не принимаются`() {
        val wrong = listOf("<html>", "{}", release("latest"), release("v0.3.0-beta"), release("v0.3.0", url = "http://example.test/a.apk"))
        for (text in wrong) assertFailsWith<IllegalArgumentException>(text) { readRelease(text, installed = "0.2.0", kind = "apk") }
    }
}

internal fun release(
    tag: String,
    file: String = "meshmap-${tag.removePrefix("v")}.apk",
    url: String = "https://example.test/$file",
    size: Int = 10,
    digest: String = "null",
) = """
    {"tag_name":"$tag","draft":false,"assets":[
      {"name":"meshmap-server.zip","size":1,"browser_download_url":"https://example.test/server.zip"},
      {"name":"$file","size":$size,"digest":$digest,"browser_download_url":"$url","state":"uploaded"}
    ]}
""".trimIndent()
