package app.meshmap.update

import app.meshmap.journal.Journal
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

class GitHubUpdatesTest {
    private val apk = ByteArray(300_000) { it.toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val release = Release("0.3.0", "https://example.test/meshmap-0.3.0.apk", apk.size.toLong(), sum)

    private val folder = Files.createTempDirectory("update").toFile()
    private val requests = mutableListOf<HttpExchange>()
    private var answer: (HttpExchange) -> Unit = { it.reply(200, apk) }
    private var accepted = true

    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { exchange ->
            requests += exchange
            exchange.use { answer(it) }
        }
        start()
    }

    /** Адреса в приложении только с шифрованием, поэтому на тестовый сервер запросы сворачивают уже здесь. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val local = "http://127.0.0.1:${server.address.port}".toHttpUrl().newBuilder().encodedPath(chain.request().url.encodedPath).build()
        chain.proceed(chain.request().newBuilder().url(local).build())
    }.build()
    private val updates = GitHubUpdates(updatesHttp(client), "0.2.0", folder.toOkioPath(), Journal.Silent) { accepted }

    @AfterTest
    fun stop() {
        server.stop(0)
        threads.shutdownNow()
        folder.deleteRecursively()
    }

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(20_000) { block() } }

    private fun files() = folder.list().orEmpty().toList()

    @Test
    fun `Находит новую версию и сообщает о себе только номер версии`() = test {
        answer = { it.reply(200, release("v0.3.0").encodeToByteArray()) }
        assertEquals("0.3.0", (updates.check() as Checked.Found).release.version)
        val request = requests.single()
        assertEquals("/repos/gaboter/meshmap/releases/latest", request.requestURI.toString())
        assertEquals("meshmap/0.2.0", request.requestHeaders.getFirst("User-Agent"))
    }

    @Test
    fun `Нет выпусков значит версия последняя, а отказ и мусор значат, что проверить не вышло`() = test {
        answer = { it.reply(404) }
        assertEquals(Checked.Latest, updates.check())
        answer = { it.reply(403) }
        assertEquals(Checked.NoAnswer, updates.check())
        answer = { it.reply(200, "<html>".encodeToByteArray()) }
        assertEquals(Checked.NoAnswer, updates.check())
        server.stop(0)
        assertEquals(Checked.NoAnswer, updates.check())
    }

    @Test
    fun `Скачивает один раз`() = test {
        folder.resolve("meshmap-0.2.5.apk").writeText("старый")
        val progress = mutableListOf<Float>()
        val path = (updates.download(release, progress::add) as Downloaded.Ready).path
        assertContentEquals(apk, File(path).readBytes())
        assertEquals(listOf("meshmap-0.3.0.apk"), files())
        assertEquals(progress.sorted(), progress)
        assertEquals(1f, progress.last())
        assertEquals(path, updates.ready())

        assertEquals(Downloaded.Ready(path), updates.download(release) {})
        assertEquals(1, requests.size)
    }

    @Test
    fun `Чужой, испорченный, короткий и длинный файл удаляется`() = test {
        assertEquals(Downloaded.Broken, updates.download(release.copy(sha256 = "0".repeat(64))) {})
        assertEquals(Downloaded.Broken, updates.download(release.copy(bytes = apk.size + 1L, sha256 = null)) {})
        assertEquals(Downloaded.Broken, updates.download(release.copy(bytes = 10, sha256 = null)) {})
        accepted = false
        assertEquals(Downloaded.Broken, updates.download(release) {})
        assertEquals(emptyList(), files())
    }

    @Test
    fun `После обрыва не остаётся обрывков, а вторая попытка удаётся`() = test {
        answer = { exchange ->
            exchange.sendResponseHeaders(200, apk.size.toLong())
            exchange.responseBody.write(apk, 0, 100_000)
            error("обрыв")
        }
        assertEquals(Downloaded.Failed, updates.download(release) {})
        assertEquals(emptyList(), files())
        answer = { it.reply(200, apk) }
        assertTrue(updates.download(release) {} is Downloaded.Ready)
    }

    @Test
    fun `Отмена обрывает зависшее скачивание`() = test {
        val stuck = CountDownLatch(1)
        answer = { exchange ->
            exchange.sendResponseHeaders(200, apk.size.toLong())
            exchange.responseBody.write(apk, 0, 100_000)
            exchange.responseBody.flush()
            stuck.await()
        }
        val started = CompletableDeferred<Unit>()
        val job = CoroutineScope(Dispatchers.Default).launch { updates.download(release) { started.complete(Unit) } }
        started.await()
        withTimeout(3_000) { job.cancelAndJoin() }
        stuck.countDown()
        assertEquals(emptyList(), files())
    }

    @Test
    fun `Уборка оставляет только то, что ещё можно поставить`() = test {
        val names = listOf("meshmap-0.3.0.apk", "meshmap-0.3.0.apk.part")
        names.forEach { folder.resolve(it).writeText("") }
        updates.cleanUp()
        assertEquals(names.take(1), files())
        accepted = false
        updates.cleanUp()
        assertEquals(emptyList(), files())
        assertNull(updates.ready())
    }
}

private fun HttpExchange.reply(code: Int, body: ByteArray = ByteArray(0)) {
    sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
    responseBody.write(body)
}
