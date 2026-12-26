package io.legado.app.help

import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.utils.NetworkUtils
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class JsExtensionsConnectTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private var originalAdapter: ReaderAdapterInterface? = null

    @BeforeEach
    fun startServer() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/") { exchange ->
            val header = exchange.requestHeaders.getFirst("X-Connect-Test") ?: "missing"
            val path = exchange.requestURI.path
            fun respond(body: String, headers: Boolean = true) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
                if (headers) {
                    exchange.responseHeaders.add("Set-Cookie", "reader_ext=abc; Path=/")
                }
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            when (path) {
                "/ajax-one", "/ajax-two" -> respond("body:$path:$header")
                "/get", "/head", "/post" -> {
                    exchange.responseHeaders.add("Set-Cookie", "reader_ext=abc; Path=/")
                    if (path == "/head") {
                        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
                        exchange.responseHeaders.add("X-Connect-Test", header)
                        exchange.sendResponseHeaders(200, -1)
                        exchange.close()
                    } else if (path == "/post") {
                        val requestBody = exchange.requestBody.bufferedReader().use { it.readText() }
                        respond("post:$requestBody:$header", headers = false)
                    } else {
                        respond("get:$header", headers = false)
                    }
                }
                else -> respond("ok:$header")
            }
        }
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `single argument connect returns an error StrResponse when the request fails`() {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val url = "http://127.0.0.1:$closedPort/chapter"

        val response = TestJsExtensions.connect(url)

        assertEquals(url, response.url())
        assertNotNull(response.body())
        assertTrue(response.body()!!.isNotBlank())
    }

    @Test
    fun `single argument connect forces plain HTTP even when the rule opts into webView`() {
        val remoteWebViewCalls = AtomicInteger()
        ReaderAdapterHelper.setAdapter(SentinelAdapter(remoteWebViewCalls))

        val response = TestJsExtensions.connect(
            "http://127.0.0.1:${server.address.port}/single,{\"webView\":true}"
        )

        assertEquals("ok:missing", response.body())
        assertEquals(0, remoteWebViewCalls.get())
    }

    @Test
    fun `header connect overload keeps headers and also forces plain HTTP`() {
        val remoteWebViewCalls = AtomicInteger()
        ReaderAdapterHelper.setAdapter(SentinelAdapter(remoteWebViewCalls))

        val response = TestJsExtensions.connect(
            "http://127.0.0.1:${server.address.port}/header,{\"webView\":true}",
            "{\"X-Connect-Test\":\"present\"}"
        )

        assertEquals("ok:present", response.body())
        assertEquals(0, remoteWebViewCalls.get())
    }

    @Test
    fun `ajax returns text and converts network failures to readable messages`() {
        val base = "http://127.0.0.1:${server.address.port}"
        assertEquals(
            "body:/ajax-one:missing",
            TestJsExtensions.ajax("$base/ajax-one")
        )

        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val failed = TestJsExtensions.ajax("http://127.0.0.1:$closedPort/fail")
        assertNotNull(failed)
        assertTrue(failed!!.isNotBlank())
    }

    @Test
    fun `ajaxAll issues concurrent requests and preserves input order`() {
        val base = "http://127.0.0.1:${server.address.port}"
        val responses = TestJsExtensions.ajaxAll(
            arrayOf("$base/ajax-one", "$base/ajax-two")
        )

        assertEquals(2, responses.size)
        assertEquals(
            "body:/ajax-one:missing",
            responses[0]?.body()
        )
        assertEquals(
            "body:/ajax-two:missing",
            responses[1]?.body()
        )
    }

    @Test
    fun `get head and post preserve headers bodies and persist response cookies`() {
        val base = "http://127.0.0.1:${server.address.port}"
        val headers = mapOf("X-Connect-Test" to "present")

        val get = TestJsExtensions.get("$base/get", headers)
        assertEquals("get:present", get.body())
        val head = TestJsExtensions.head("$base/head", headers)
        assertEquals("present", head.header("X-Connect-Test"))
        assertEquals(200, head.statusCode())
        val post = TestJsExtensions.post("$base/post", "payload", headers)
        assertEquals("post:payload:present", post.body())

        val cookieTag = NetworkUtils.getSubDomain("$base/get")
        assertEquals("abc", TestJsExtensions.getCookie("${cookieTag}_cookieJar", "reader_ext"))
    }

    private object TestJsExtensions : JsExtensions {
        override val source = null
        override val userNameSpace = "js-extensions-connect-test"
        override val logger: DebugLog? = null
    }

    private class SentinelAdapter(
        private val remoteWebViewCalls: AtomicInteger
    ) : ReaderAdapterInterface {
        override fun getWorkDir(vararg subDirFiles: String): String = ""

        override fun getWorkDir(subPath: String): String = ""

        override fun getCacheDir(): String = ""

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
        ): StrResponse? {
            remoteWebViewCalls.incrementAndGet()
            throw AssertionError("connect 不应走远程 WebView")
        }
    }

    private inner class TempAdapter(private val root: Path) : ReaderAdapterInterface {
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
