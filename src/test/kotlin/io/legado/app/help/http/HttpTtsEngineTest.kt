package io.legado.app.help.http

import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.data.entities.HttpTTS
import io.legado.app.model.DebugLog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class HttpTtsEngineTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val flakyRequests = AtomicInteger()
    private val silentRequests = AtomicInteger()
    private val lastQuery = AtomicReference("")
    private val passthroughQuery = AtomicReference("")
    private val passthroughBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x55)

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TestAdapter(tempDir))
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/flaky") { exchange ->
            flakyRequests.incrementAndGet()
            lastQuery.set(exchange.requestURI.rawQuery ?: "")
            val attempt = flakyRequests.get()
            if (attempt <= 2) {
                val body = """{"error":"temporary","attempt":$attempt}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(500, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } else {
                val body = "ID3".toByteArray() + ByteArray(64)
                exchange.responseHeaders.add("Content-Type", "audio/mpeg")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.createContext("/silent") { exchange ->
            silentRequests.incrementAndGet()
            val body = """{"error":"always down"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(503, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/passthrough") { exchange ->
            passthroughQuery.set(exchange.requestURI.rawQuery ?: "")
            exchange.responseHeaders.add("Content-Type", "audio/x-reader-test")
            exchange.sendResponseHeaders(200, passthroughBytes.size.toLong())
            exchange.responseBody.use { it.write(passthroughBytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterEach
    fun tearDown() {
        server.stop(0)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `retries transient errors and returns the real audio response`() {
        val tts = HttpTTS(
            name = "flaky",
            url = "$baseUrl/flaky?text={{speakText}}&speed={{speakSpeed}}",
            contentType = "audio/.*"
        )

        val result = runBlocking {
            HttpTtsEngine.fetch(
                tts,
                "嘉明 测试",
                7,
                maxAttempts = 4,
                retryDelayMs = 1
            )
        }

        assertFalse(result.fallback)
        assertEquals("audio/mpeg", result.contentType)
        assertTrue(result.bytes.size > 20)
        assertTrue(result.bytes.copyOfRange(0, 3).contentEquals("ID3".toByteArray()))
        assertEquals(3, flakyRequests.get())
        val decodedQuery = URLDecoder.decode(lastQuery.get(), Charsets.UTF_8)
        assertTrue(decodedQuery.contains("speed=7"), decodedQuery)
        assertTrue(decodedQuery.contains("text=嘉明 测试"), decodedQuery)
    }

    @Test
    fun `returns a valid silent wav after all upstream retries fail`() {
        val tts = HttpTTS(
            name = "silent",
            url = "$baseUrl/silent?text={{speakText}}&speed={{speakSpeed}}"
        )

        val result = runBlocking {
            HttpTtsEngine.fetch(
                tts,
                "失败测试",
                5,
                maxAttempts = 3,
                retryDelayMs = 1
            )
        }

        assertTrue(result.fallback)
        assertEquals("audio/wav", result.contentType)
        assertEquals("RIFF", result.bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WAVE", result.bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        assertTrue(result.bytes.size > 44)
        assertEquals(3, silentRequests.get())
    }

    @Test
    fun `speak bindings roundtrip encoded text and declared response bytes pass through`() {
        val tts = HttpTTS(
            name = "passthrough",
            url = "$baseUrl/passthrough?text={{speakText}}&speed={{speakSpeed}}"
        )

        val result = runBlocking {
            HttpTtsEngine.fetch(
                tts,
                "声音 & 测试",
                9,
                maxAttempts = 1
            )
        }

        assertFalse(result.fallback)
        assertEquals("audio/x-reader-test", result.contentType)
        assertArrayEquals(passthroughBytes, result.bytes)
        val decodedQuery = URLDecoder.decode(passthroughQuery.get(), Charsets.UTF_8)
        assertTrue(decodedQuery.contains("text=声音 & 测试"), decodedQuery)
        assertTrue(decodedQuery.contains("speed=9"), decodedQuery)
    }

    @Test
    fun `URL and login scripts share source jsLib and speak bindings`() {
        val tts = HttpTTS(
            name = "library",
            url = "<js>r86TtsUrl(speakText, speakSpeed)</js>",
            jsLib = "var r86Token='LIB_OK'; " +
                "function r86TtsUrl(t,s){ return '$baseUrl/passthrough?from=lib&text=' + " +
                "encodeURIComponent(t) + '&speed=' + s; }",
            loginCheckJs = "if (r86Token !== 'LIB_OK') { throw new Error('missing jsLib'); } result",
            contentType = "audio/x-reader-test"
        )

        val result = runBlocking {
            HttpTtsEngine.fetch(
                tts,
                "共享库",
                11,
                maxAttempts = 1
            )
        }

        assertFalse(result.fallback)
        assertEquals("audio/x-reader-test", result.contentType)
        assertArrayEquals(passthroughBytes, result.bytes)
        val decodedQuery = URLDecoder.decode(passthroughQuery.get(), Charsets.UTF_8)
        assertTrue(decodedQuery.contains("from=lib"), decodedQuery)
        assertTrue(decodedQuery.contains("text=共享库"), decodedQuery)
        assertTrue(decodedQuery.contains("speed=11"), decodedQuery)
    }

    private class TestAdapter(private val root: Path) : ReaderAdapterInterface {
        override fun getWorkDir(vararg subDirFiles: String): String {
            var path = root
            subDirFiles.filter { it.isNotEmpty() }.forEach { path = path.resolve(it) }
            return path.toString()
        }

        override fun getWorkDir(subPath: String): String =
            if (subPath.isEmpty()) root.toString() else root.resolve(subPath).toString()

        override fun getCacheDir(): String = root.resolve("cache").toString()

        override suspend fun getStrResponseByRemoteWebview(
            url: String?,
            html: String?,
            encode: String?,
            tag: String?,
            headerMap: Map<String, String>?,
            sourceRegex: String?,
            javaScript: String?,
            proxy: String?,
            post: Boolean,
            body: String?,
            userNameSpace: String,
            debugLog: DebugLog?
        ): StrResponse? = null
    }
}
