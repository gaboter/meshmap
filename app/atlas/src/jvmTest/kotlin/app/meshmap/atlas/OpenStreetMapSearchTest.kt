package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.net.OkHttpNet
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

class OpenStreetMapSearchTest {
    private var code = 200
    private var asked: Pair<String, String?>? = null
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/search") { exchange ->
            asked = exchange.requestURI.query.substringAfter("&q=") to exchange.requestHeaders.getFirst("User-Agent")
            val answer = """[{"lat":"60.5","lon":"30.5","display_name":"Озеро, Область","boundingbox":["60","61","30","31"],"address":{"state":"Область"}}]"""
            exchange.sendResponseHeaders(code, 0)
            exchange.responseBody.use { it.write(answer.toByteArray()) }
        }
        start()
    }
    private val search = OpenStreetMapSearch(OkHttpNet(OkHttpClient()), "1.2", "http://127.0.0.1:${server.address.port}")

    @AfterTest
    fun cleanUp() = server.stop(0)

    @Test
    fun `place is asked by name and refusals are told apart`() = runBlocking {
        val found = assertIs<SearchResult.Found>(search.find(" Озеро & лес+100% ")).places.single()
        assertEquals("Озеро & лес+100%" to "meshmap/1.2", asked)
        assertEquals(Triple("Озеро", "Область", Place(60.5, 30.5)), Triple(found.title, found.note, found.place))
        code = 500
        assertEquals(SearchResult.Failed, search.find("лес"))
        server.stop(0)
        assertEquals(SearchResult.NoInternet, search.find("лес"))
    }
}
