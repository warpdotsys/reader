package io.legado.app.model

import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.help.SharedJsLibrary
import io.legado.app.help.http.StrResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class SourceCallBackTest {

    @field:TempDir
    lateinit var tempDir: Path

    private var originalAdapter: ReaderAdapterInterface? = null
    private var libraryServer: HttpServer? = null

    @BeforeEach
    fun installAdapter() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
    }

    @AfterEach
    fun restoreAdapter() {
        libraryServer?.stop(0)
        ReaderAdapterHelper.setAdapter(originalAdapter!!)
    }

    @Test
    fun `pure jsLib prelude is available to source scripts`() {
        val source = BookSource(
            bookSourceUrl = "https://source.example/js-lib",
            bookSourceName = "Library"
        ).apply {
            jsLib = "function libraryLabel(value) { return 'LIB-' + value; }"
            setUserNameSpace("lib-${UUID.randomUUID()}")
        }

        val evaluation = source.evalJSDetailed("libraryLabel('ready')")

        assertTrue(evaluation.isSuccess)
        assertEquals("LIB-ready", evaluation.value)
    }

    @Test
    fun `jsLib JSON downloads remote source once and reuses cached code`() {
        val requests = AtomicInteger()
        val server = HttpServer.create(
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0),
            0
        )
        libraryServer = server
        server.createContext("/helper.js") { exchange ->
            requests.incrementAndGet()
            val bytes = "function remoteLabel(v) { return 'REMOTE-' + v; }"
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/javascript")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val url = "http://127.0.0.1:${server.address.port}/helper.js"
        val namespace = "remote-lib-${UUID.randomUUID()}"
        val declaration = """{"helper":"$url"}"""

        val first = SharedJsLibrary.resolve(declaration, namespace)
        val second = SharedJsLibrary.resolve(declaration, namespace)
        val source = BookSource(
            bookSourceUrl = "https://source.example/remote-lib",
            bookSourceName = "Remote"
        ).apply {
            jsLib = declaration
            setUserNameSpace(namespace)
        }
        val evaluation = source.evalJSDetailed("remoteLabel('ok')")

        assertEquals(1, first.size)
        assertEquals(first, second)
        assertEquals(1, requests.get())
        assertEquals("REMOTE-ok", evaluation.value)
    }

    @Test
    fun `callBackJs receives event result and entities and respects eventListener`() {
        val source = BookSource(
            bookSourceUrl = "https://source.example/callback",
            bookSourceName = "Callback",
            eventListener = true,
            ruleContent = ContentRule(
                callBackJs = "book.putVariable('lastEvent', libraryLabel(event) + ':' + (result || ''))"
            )
        ).apply {
            jsLib = "function libraryLabel(v) { return 'EVT-' + v; }"
        }
        val book = Book(
            bookUrl = "https://source.example/book",
            origin = source.bookSourceUrl,
            name = "Book"
        )
        val chapter = BookChapter(
            index = 3,
            title = "Chapter 4",
            url = "https://source.example/c3",
            baseUrl = "https://source.example/"
        )
        val namespace = "callback-${UUID.randomUUID()}"

        val outcome = runBlocking {
            SourceCallBack.dispatchCallback(
                source,
                book,
                chapter,
                SourceCallBack.START_READ,
                "42",
                namespace
            )
        }

        assertTrue(outcome.ran)
        assertEquals("EVT-startRead:42", book.variableMap["lastEvent"])

        val clickOutcome = runBlocking {
            SourceCallBack.dispatchCallback(
                source,
                book,
                chapter,
                SourceCallBack.CLICK_CUSTOM_BUTTON,
                "click",
                namespace
            )
        }
        assertTrue(clickOutcome.ran)
        assertEquals("EVT-clickCustomButton:click", book.variableMap["lastEvent"])

        val longClickOutcome = runBlocking {
            SourceCallBack.dispatchCallback(
                source,
                book,
                chapter,
                SourceCallBack.LONG_CLICK_CUSTOM_BUTTON,
                "hold",
                namespace
            )
        }
        assertTrue(longClickOutcome.ran)
        assertEquals("EVT-longClickCustomButton:hold", book.variableMap["lastEvent"])

        source.eventListener = false
        book.putVariable("lastEvent", "")
        val disabled = runBlocking {
            SourceCallBack.dispatchCallback(
                source,
                book,
                chapter,
                SourceCallBack.START_READ,
                "ignored",
                namespace
            )
        }
        assertFalse(disabled.ran)
        assertEquals("", book.variableMap["lastEvent"])
    }

    @Test
    fun `callbacks reject unknown event names`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                SourceCallBack.dispatchCallback(
                    BookSource(),
                    null,
                    null,
                    "madeUpEvent",
                    null,
                    "event-validation"
                )
            }
        }
    }

    @Test
    fun `payAction supports web links reload flag and side effect completion`() {
        val book = Book(
            bookUrl = "https://source.example/book",
            origin = "https://source.example/pay",
            name = "Pay Book"
        )
        val chapter = BookChapter(
            index = 8,
            title = "Chapter 9",
            url = "https://source.example/c8",
            baseUrl = "https://source.example/"
        )
        fun source(script: String) = BookSource(
            bookSourceUrl = "https://source.example/pay",
            bookSourceName = "Pay",
            ruleContent = ContentRule(payAction = script)
        )

        val urlResult = runBlocking {
            SourceCallBack.runPayAction(
                source("'https://pay.example/checkout?chapter=' + chapter.getIndex()"),
                book,
                chapter,
                "pay-${UUID.randomUUID()}"
            )
        }
        val reloadResult = runBlocking {
            SourceCallBack.runPayAction(
                source("true"),
                book,
                chapter,
                "pay-${UUID.randomUUID()}"
            )
        }
        val completedResult = runBlocking {
            SourceCallBack.runPayAction(
                source("book.putVariable('paid', 'yes')"),
                book,
                chapter,
                "pay-${UUID.randomUUID()}"
            )
        }

        assertTrue(urlResult is SourceCallBack.PayActionResult.Url)
        assertEquals(
            "https://pay.example/checkout?chapter=8",
            (urlResult as SourceCallBack.PayActionResult.Url).url
        )
        assertEquals(SourceCallBack.PayActionResult.Reload, reloadResult)
        assertEquals(SourceCallBack.PayActionResult.Completed, completedResult)
        assertEquals("yes", book.variableMap["paid"])
    }

    @Test
    fun `payAction refuses non-web result protocols`() {
        val source = BookSource(
            bookSourceUrl = "https://source.example/pay",
            ruleContent = ContentRule(payAction = "'javascript:alert(1)'")
        )
        val book = Book(
            bookUrl = "https://source.example/book",
            origin = source.bookSourceUrl
        )
        val chapter = BookChapter(index = 0, title = "Start", url = "https://source.example/c0")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                SourceCallBack.runPayAction(
                    source,
                    book,
                    chapter,
                    "pay-invalid-${UUID.randomUUID()}"
                )
            }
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

        override suspend fun getStrResponseByRemoteWebview(
            request: RemoteWebviewRequest
        ): StrResponse? = null
    }
}
