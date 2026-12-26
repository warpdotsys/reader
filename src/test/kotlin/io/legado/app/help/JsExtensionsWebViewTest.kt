package io.legado.app.help

import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.MediaPlaybackRequest
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import kotlinx.coroutines.runBlocking
import com.htmake.reader.init.ReaderAdapter
import com.htmake.reader.utils.RemoteWebview
import io.vertx.core.json.JsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

class JsExtensionsWebViewTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private var originalAdapter: ReaderAdapterInterface? = null
    private var originalRemoteApi: String = ""
    private var originalRemoteTimeout: Long = 0
    private val capturedRendererRequest = AtomicReference<JsonObject>()

    @BeforeEach
    fun startRendererFixture() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        originalRemoteApi = RemoteWebview.remoteWebviewApi
        originalRemoteTimeout = RemoteWebview.requestTimeoutMs
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/render.html") { exchange ->
            val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val request = JsonObject(raw)
            capturedRendererRequest.set(request)
            if (request.getString("js_source") == "slow") {
                runCatching { Thread.sleep(500) }
            }
            val bytes = "remote-rendered".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        RemoteWebview.setRemoteApi("http://127.0.0.1:${server.address.port}")
    }

    @AfterEach
    fun stopRendererFixture() {
        server.stop(0)
        RemoteWebview.setRemoteApi(originalRemoteApi)
        RemoteWebview.requestTimeoutMs = originalRemoteTimeout
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `webView reaches the remote renderer with html url and javascript`() {
        ReaderAdapterHelper.setAdapter(ReaderAdapter)

        val body = TestJsExtensions(null).webView(
            html = "<html><body>seed</body></html>",
            url = "https://target.test/page",
            js = "return document.body.innerText"
        )

        assertEquals("remote-rendered", body)
        val request = capturedRendererRequest.get()
        assertEquals("https://target.test/page", request.getString("url"))
        assertEquals("<html><body>seed</body></html>", request.getString("html"))
        assertEquals("return document.body.innerText", request.getString("js_source"))
        assertEquals("GET", request.getString("http_method"))
        assertEquals("webview-e2e", request.getString("userNS"))
        assertEquals("target.test", request.getString("sourceHost"))
        assertEquals(false, request.getBoolean("cacheFirst"))
        assertEquals(0L, request.getLong("delayTime"))
        assertNull(request.getString("overrideUrlRegex"))
        assertNull(request.getString("resultMode"))
    }

    @Test
    fun `webView overloads preserve source context cache delay and capture modes`() {
        val calls = ArrayList<CapturedCall>()
        val adapter = CapturingAdapter(tempDir, calls)
        ReaderAdapterHelper.setAdapter(adapter)
        val source = BookSource(
            bookSourceUrl = "https://source.test/book",
            header = """{"X-WebView":"present"}"""
        ).apply { setUserNameSpace("webview-capture") }
        val extensions = TestJsExtensions(source)

        assertEquals(
            "rendered",
            extensions.webView(
                "<p>html</p>",
                "https://target.test/first",
                "return 1",
                true
            )
        )
        assertEquals(
            "rendered",
            extensions.webViewGetSource(
                null,
                "https://target.test/second",
                "return 2",
                "api/data",
                true,
                250
            )
        )
        assertEquals(
            "rendered",
            extensions.webViewGetOverrideUrl(
                "<p>redirect</p>",
                "https://target.test/third",
                "return 3",
                "https://target\\.test/login",
                true,
                300
            )
        )

        assertEquals(3, calls.size)
        val first = calls[0]
        assertEquals("https://target.test/first", first.url)
        assertEquals("<p>html</p>", first.html)
        assertEquals("return 1", first.javaScript)
        assertNull(first.sourceRegex)
        assertNull(first.overrideUrlRegex)
        assertEquals(true, first.cacheFirst)
        assertEquals(0L, first.delayTime)
        assertNull(first.resultMode)
        assertEquals(source.key, first.tag)
        assertEquals("webview-capture", first.userNameSpace)
        assertEquals("present", first.headerMap?.get("X-WebView"))
        assertTrue(!first.post && first.body == null)

        val second = calls[1]
        assertEquals("https://target.test/second", second.url)
        assertEquals("return 2", second.javaScript)
        assertEquals("api/data", second.sourceRegex)
        assertEquals("url", second.resultMode)
        assertEquals(true, second.cacheFirst)
        assertEquals(250L, second.delayTime)
        assertEquals(source.key, second.tag)

        val third = calls[2]
        assertEquals("<p>redirect</p>", third.html)
        assertEquals("return 3", third.javaScript)
        assertEquals("https://target\\.test/login", third.overrideUrlRegex)
        assertEquals(true, third.cacheFirst)
        assertEquals(300L, third.delayTime)
        assertNull(third.sourceRegex)
        assertNull(third.resultMode)
    }

    @Test
    fun `media player bridges forward video and audio requests to the adapter`() {
        val calls = ArrayList<CapturedCall>()
        val mediaCalls = ArrayList<MediaPlaybackRequest>()
        val adapter = CapturingAdapter(tempDir, calls, mediaCalls)
        ReaderAdapterHelper.setAdapter(adapter)
        val source = BookSource(bookSourceUrl = "https://source.test/media")
        val extensions = TestJsExtensions(source)

        extensions.openVideoPlayer("https://media.test/video.mp4", "视频")
        extensions.openVideoPlayer("https://media.test/video.mp4", "悬浮视频", true)
        extensions.openAudioPlayer("https://media.test/audio.mp3", "音频")
        extensions.openAudioPlayer("https://media.test/audio.mp3", "悬浮音频", true)

        assertEquals(4, mediaCalls.size)
        assertEquals(
            MediaPlaybackRequest(
                url = "https://media.test/video.mp4",
                title = "视频",
                isAudio = false,
                isFloat = false,
                sourceKey = source.key,
                sourceName = "",
                userNameSpace = "webview-e2e"
            ),
            mediaCalls[0]
        )
        assertTrue(mediaCalls[1].isFloat)
        assertTrue(mediaCalls[2].isAudio)
        assertTrue(mediaCalls[3].isAudio && mediaCalls[3].isFloat)
    }

    @Test
    fun `androidId exposes a stable installation id backed by workDir file`() {
        InstallationId.clearCacheForTests()
        ReaderAdapterHelper.setAdapter(CapturingAdapter(tempDir, ArrayList()))
        val extensions = TestJsExtensions(null)

        val first = extensions.androidId()
        val second = extensions.androidId()

        assertTrue(Regex("^[0-9a-f]{16}$").matches(first), first)
        assertEquals(first, second)
        val stored = tempDir.resolve("storage/device/android-id").toFile()
        assertTrue(stored.isFile, stored.path)
        assertEquals(first, stored.readText().trim())
    }

    @Test
    fun `webView enforces the engine level timeout`() {
        ReaderAdapterHelper.setAdapter(ReaderAdapter)
        RemoteWebview.requestTimeoutMs = 120

        val error = assertThrows(IOException::class.java) {
            TestJsExtensions(null).webView(
                html = null,
                url = "https://target.test/slow",
                js = "slow"
            )
        }
        assertTrue(error.message.orEmpty().contains("WebView 请求超时"), error.message)
    }

    @Test
    fun `rule evaluation fields reach the remote renderer`() {
        ReaderAdapterHelper.setAdapter(ReaderAdapter)

        val body = runBlocking {
            RemoteWebview.getStrResponse(
                url = "https://target.test/webjs",
                html = "<div>seed</div>",
                javaScript = "return result.title",
                userNameSpace = "webview-rule",
                cacheFirst = true,
                ruleResult = "{\"title\":\"rule-result\"}",
                isRule = true
            ).body
        }

        assertEquals("remote-rendered", body)
        val request = capturedRendererRequest.get()
        assertEquals("{\"title\":\"rule-result\"}", request.getString("result"))
        assertEquals(true, request.getBoolean("isRule"))
        assertEquals(true, request.getBoolean("cacheFirst"))
    }

    private class TestJsExtensions(override val source: BaseSource?) : JsExtensions {
        override val userNameSpace: String = source?.userNameSpace?.takeIf { it.isNotEmpty() } ?: "webview-e2e"
        override val logger: DebugLog? = null
    }

    private data class CapturedCall(
        val url: String?,
        val html: String?,
        val tag: String?,
        val headerMap: Map<String, String>?,
        val sourceRegex: String?,
        val javaScript: String?,
        val post: Boolean,
        val body: String?,
        val userNameSpace: String,
        val cacheFirst: Boolean,
        val overrideUrlRegex: String?,
        val delayTime: Long,
        val resultMode: String?
    )

    private class CapturingAdapter(
        private val root: Path,
        private val calls: MutableList<CapturedCall>,
        private val mediaCalls: MutableList<MediaPlaybackRequest> = ArrayList()
    ) : ReaderAdapterInterface {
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
        ): StrResponse? {
            return getStrResponseByRemoteWebview(
                RemoteWebviewRequest(
                    url = url,
                    html = html,
                    encode = encode,
                    tag = tag,
                    headerMap = headerMap,
                    sourceRegex = sourceRegex,
                    javaScript = javaScript,
                    proxy = proxy,
                    post = post,
                    body = body,
                    userNameSpace = userNameSpace,
                    debugLog = debugLog
                )
            )
        }

        override suspend fun getStrResponseByRemoteWebview(
            request: RemoteWebviewRequest
        ): StrResponse? {
            calls.add(
                CapturedCall(
                    url = request.url,
                    html = request.html,
                    tag = request.tag,
                    headerMap = request.headerMap,
                    sourceRegex = request.sourceRegex,
                    javaScript = request.javaScript,
                    post = request.post,
                    body = request.body,
                    userNameSpace = request.userNameSpace,
                    cacheFirst = request.cacheFirst,
                    overrideUrlRegex = request.overrideUrlRegex,
                    delayTime = request.delayTime,
                    resultMode = request.resultMode
                )
            )
            return StrResponse(request.url ?: "", "rendered")
        }

        override fun openMediaPlayer(request: MediaPlaybackRequest): Boolean {
            mediaCalls.add(request)
            return true
        }
    }
}
