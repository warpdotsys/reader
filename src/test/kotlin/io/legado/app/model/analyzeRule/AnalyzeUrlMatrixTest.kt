package io.legado.app.model.analyzeRule

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.getProxyClient
import io.legado.app.model.DebugLog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class AnalyzeUrlMatrixTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val lastMethod = AtomicReference("")
    private val lastRawQuery = AtomicReference("")
    private val lastBody = AtomicReference("")
    private val lastContentType = AtomicReference("")
    private val lastHeaders = AtomicReference<Map<String, String>>(emptyMap())

    @BeforeEach
    fun startServer() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/record") { exchange -> record(exchange, "recorded") }
        server.createContext("/upload") { exchange -> record(exchange, "uploaded") }
        server.createContext("/step1") { exchange -> respondText(exchange, "step1") }
        server.createContext("/step2") { exchange -> respondText(exchange, "step2") }
        server.createContext("/start/done") { exchange -> respondText(exchange, "done") }
        server.createContext("/gbk-header") { exchange ->
            val bytes = "<html><body>中文标题</body></html>".toByteArray(charset("GBK"))
            exchange.responseHeaders.add("Content-Type", "text/html; charset=GBK")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/gbk-meta") { exchange ->
            val bytes = "<html><head><meta charset=\"gbk\"></head><body>中文页面</body></html>"
                .toByteArray(charset("GBK"))
            exchange.responseHeaders.add("Content-Type", "text/html")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/binary") { exchange ->
            val bytes = byteArrayOf(0, 1, 15, 16, 127, -128, -1)
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    private fun book() = Book().apply { setUserNameSpace("r84") }

    private fun source() = BookSource(
        bookSourceUrl = "$baseUrl/source",
        bookSourceName = "R84 书源"
    ).apply { setUserNameSpace("r84") }

    private fun record(exchange: HttpExchange, response: String) {
        lastMethod.set(exchange.requestMethod)
        lastRawQuery.set(exchange.requestURI.rawQuery ?: "")
        lastBody.set(exchange.requestBody.readAllBytes().toString(Charsets.UTF_8))
        lastContentType.set(exchange.requestHeaders.getFirst("Content-Type") ?: "")
        lastHeaders.set(
            exchange.requestHeaders.entries.associate {
                it.key.lowercase() to it.value.joinToString(",")
            }
        )
        respondText(exchange, response)
    }

    private fun respondText(exchange: HttpExchange, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    @Test
    fun `url inline js executes sequentially and at-js can consume result`() {
        val chained = AnalyzeUrl(
            "<js>'$baseUrl/step1'</js><js>result.replace('step1','step2')</js>",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("step2", chained.body)

        val wrapped = AnalyzeUrl(
            "<js>'$baseUrl/step1'</js>@result<js>result.replace('step1','step2')</js>",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("step2", wrapped.body)

        val trailing = AnalyzeUrl(
            "$baseUrl/start@js:result + '/done'",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("done", trailing.body)
    }

    @Test
    fun `url template expressions evaluate page globals`() {
        val result = AnalyzeUrl(
            "$baseUrl/record?p={{ page + 10 }}&label={{ 'p' + page }}",
            page = 2,
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("recorded", result.body)
        assertEquals("p=12&label=p2", lastRawQuery.get())
    }

    @Test
    fun `page placeholders choose by page and clamp to last item`() {
        AnalyzeUrl(
            "$baseUrl/record?p=<1,2,99>&v=<x,y>",
            page = 2,
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("p=2&v=y", lastRawQuery.get())

        AnalyzeUrl(
            "$baseUrl/record?p=<1,2,99>",
            page = 9,
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("p=99", lastRawQuery.get())
    }

    @Test
    fun `source js login and url headers merge and default ua remains`() {
        val source = source().apply {
            header = """@js:JSON.stringify({"X-Base":"base","X-Override":"base"})"""
            putLoginHeader("""{"X-Login":"login","X-Override":"login"}""")
        }
        AnalyzeUrl(
            """$baseUrl/record,{"headers":{"X-Url":"url","X-Override":"url"}}""",
            source = source,
            ruleData = book()
        ).getStrResponse()
        val headers = lastHeaders.get()
        assertEquals("base", headers["x-base"])
        assertEquals("login", headers["x-login"])
        assertEquals("url", headers["x-url"])
        assertEquals("url", headers["x-override"])
        assertTrue(headers["user-agent"].orEmpty().isNotBlank())
    }

    @Test
    fun `json xml and raw request bodies keep their content types`() {
        AnalyzeUrl(
            """$baseUrl/record,{"method":"POST","body":"{\"value\":\"中文\"}"}""",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("POST", lastMethod.get())
        assertTrue(lastContentType.get().startsWith("application/json"))
        assertEquals("""{"value":"中文"}""", lastBody.get())

        AnalyzeUrl(
            """$baseUrl/record,{"method":"POST","headers":{"Content-Type":"application/xml"},"body":"<root><a>1</a></root>"}""",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertTrue(lastContentType.get().startsWith("application/xml"))
        assertEquals("<root><a>1</a></root>", lastBody.get())

        AnalyzeUrl(
            """$baseUrl/record,{"method":"POST","headers":{"Content-Type":"text/plain; charset=UTF-8"},"body":"raw=中文"}""",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertTrue(lastContentType.get().startsWith("text/plain"))
        assertEquals("raw=中文", lastBody.get())
    }

    @Test
    fun `upload posts multipart fields and file bytes`() {
        val analyzeUrl = AnalyzeUrl(
            """$baseUrl/upload,{"method":"POST","type":"multipart/form-data","body":"{\"note\":\"hello\",\"book\":\"fileRequest\"}"}""",
            source = source(),
            ruleData = book()
        )
        val result = runBlocking {
            analyzeUrl.upload(
                "r84.txt",
                "UPLOAD-R84-中文".toByteArray(Charsets.UTF_8),
                "text/plain"
            )
        }
        assertEquals("uploaded", result.body)
        assertTrue(lastContentType.get().startsWith("multipart/form-data; boundary="))
        val multipart = lastBody.get()
        assertTrue(multipart.contains("""name="note""""))
        assertTrue(multipart.contains("hello"))
        assertTrue(multipart.contains("""name="book"; filename="r84.txt""""))
        assertTrue(multipart.contains("Content-Type: text/plain"))
        assertTrue(multipart.contains("UPLOAD-R84-中文"))
    }

    @Test
    fun `escape and named charsets encode query and form fields`() {
        val rawServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val rawLine = AtomicReference("")
        val rawThread = thread(isDaemon = true, name = "r84-escape-http") {
            try {
                rawServer.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    rawLine.set(reader.readLine() ?: "")
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    socket.getOutputStream().write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                            "Connection: close\r\nContent-Length: 4\r\n\r\nesc!").toByteArray(Charsets.ISO_8859_1)
                    )
                    socket.getOutputStream().flush()
                }
            } catch (_: Exception) {
            }
        }
        try {
            val response = AnalyzeUrl(
                """http://127.0.0.1:${rawServer.localPort}/record?q=中文&tag=a=b,{"charset":"escape"}""",
                source = source(),
                ruleData = book()
            ).getStrResponse()
            assertEquals("esc!", response.body)
            assertEquals(
                "/record?q=%u4e2d%u6587&tag=a%3db",
                rawLine.get().split(" ").getOrNull(1)
            )
        } finally {
            rawServer.close()
            rawThread.interrupt()
        }

        AnalyzeUrl(
            """$baseUrl/record,{"method":"POST","charset":"GBK","body":"q=中文"}""",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("q=%D6%D0%CE%C4", lastBody.get())
    }

    @Test
    fun `response charset uses http header before html meta detection`() {
        val headerCharset = AnalyzeUrl(
            "$baseUrl/gbk-header",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertTrue(headerCharset.body.orEmpty().contains("中文标题"))

        val metaCharset = AnalyzeUrl(
            "$baseUrl/gbk-meta",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertTrue(metaCharset.body.orEmpty().contains("中文页面"))
    }

    @Test
    fun `shared http client carries connect read write and call timeouts`() {
        val client = getProxyClient()
        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(15_000, client.readTimeoutMillis)
        assertEquals(15_000, client.writeTimeoutMillis)
        assertEquals(20_000, client.callTimeoutMillis)
    }

    @Test
    fun `data uri decodes base64 and percent encoded bytes`() {
        assertEquals(
            "Hello R84",
            AnalyzeUrl("data:text/plain;base64,SGVsbG8gUjg0").getByteArray().toString(Charsets.UTF_8)
        )
        assertEquals(
            "中文",
            AnalyzeUrl("data:text/plain,%E4%B8%AD%E6%96%87").getByteArray().toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `binary response type returns lowercase hex text`() {
        val response = AnalyzeUrl(
            """$baseUrl/binary,{"type":"image/png"}""",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("00010f107f80ff", response.body)
    }

    @Test
    fun `http proxy authenticates and socks proxy type is configured`() {
        val proxyServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val seenAuth = AtomicReference<String?>()
        val proxyThread = thread(isDaemon = true, name = "r84-proxy") {
            repeat(3) {
                try {
                    proxyServer.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        var first = reader.readLine()
                        var auth: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Proxy-Authorization:", ignoreCase = true)) {
                                auth = line.substringAfter(':').trim()
                            }
                        }
                        assertNotNull(first)
                        val out = socket.getOutputStream()
                        if (auth == null) {
                            out.write(
                                ("HTTP/1.1 407 Proxy Authentication Required\r\n" +
                                    "Proxy-Authenticate: Basic realm=\"r84\"\r\n" +
                                    "Connection: close\r\nContent-Length: 0\r\n\r\n")
                                    .toByteArray(Charsets.ISO_8859_1)
                            )
                        } else {
                            seenAuth.set(auth)
                            val body = "proxy-ok".toByteArray(Charsets.UTF_8)
                            out.write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                                    "Connection: close\r\nContent-Length: ${body.size}\r\n\r\n")
                                    .toByteArray(Charsets.ISO_8859_1)
                            )
                            out.write(body)
                        }
                        out.flush()
                    }
                } catch (_: Exception) {
                    return@thread
                }
            }
        }
        try {
            val proxyUrl = "http://127.0.0.1:${proxyServer.localPort}@r84user@r84pass"
            val response = AnalyzeUrl(
                "http://r84.proxy.invalid/resource",
                headerMapF = mapOf("proxy" to proxyUrl),
                ruleData = book()
            ).getStrResponse()
            assertEquals("proxy-ok", response.body)
            assertEquals(
                "Basic " + Base64.getEncoder().encodeToString("r84user:r84pass".toByteArray()),
                seenAuth.get()
            )

            val socks = getProxyClient("socks5://127.0.0.1:1080")
            assertEquals(Proxy.Type.SOCKS, socks.proxy?.type())
            val address = socks.proxy?.address() as InetSocketAddress
            assertEquals("127.0.0.1", address.hostString)
            assertEquals(1080, address.port)
        } finally {
            proxyServer.close()
            proxyThread.interrupt()
        }
    }

    private class TempAdapter(private val root: Path) : ReaderAdapterInterface {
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
