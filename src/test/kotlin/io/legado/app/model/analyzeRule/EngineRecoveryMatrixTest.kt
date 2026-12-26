package io.legado.app.model.analyzeRule

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * 引擎矩阵 F09/F13/F20：并发限流记录、翻页取消，以及 OkHttp 响应关闭/消费。
 */
class EngineRecoveryMatrixTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val rateHits = AtomicInteger()
    private val invalidRateHits = AtomicInteger()
    private val rateActive = AtomicInteger()
    private val rateMaxActive = AtomicInteger()
    private val tocEntered = CountDownLatch(2)
    private val tocRelease = CountDownLatch(1)
    private val contentEntered = CountDownLatch(2)
    private val contentRelease = CountDownLatch(1)

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        executor = Executors.newCachedThreadPool()
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.executor = executor
        server.createContext("/rate") { exchange ->
            rateHits.incrementAndGet()
            val active = rateActive.incrementAndGet()
            rateMaxActive.accumulateAndGet(active, ::maxOf)
            try {
                Thread.sleep(60)
                respondText(exchange, "ok")
            } finally {
                rateActive.decrementAndGet()
            }
        }
        server.createContext("/rate-invalid") { exchange ->
            invalidRateHits.incrementAndGet()
            respondText(exchange, "ok")
        }
        server.createContext("/toc-start") { exchange ->
            respondHtml(
                exchange,
                """
                <ul id="list"><li><a href="/chapter-0">初始章</a></li></ul>
                <a class="next" href="/toc-slow-1">下一页一</a>
                <a class="next" href="/toc-slow-2">下一页二</a>
                """.trimIndent()
            )
        }
        server.createContext("/toc-slow-1") { exchange ->
            awaitSlowPage(exchange, tocEntered, tocRelease, "慢目录一")
        }
        server.createContext("/toc-slow-2") { exchange ->
            awaitSlowPage(exchange, tocEntered, tocRelease, "慢目录二")
        }
        server.createContext("/content-start") { exchange ->
            respondJson(
                exchange,
                """{"text":"首页","next":["/content-slow-1","/content-slow-2"]}"""
            )
        }
        server.createContext("/content-slow-1") { exchange ->
            awaitSlowPage(exchange, contentEntered, contentRelease, "正文慢页一")
        }
        server.createContext("/content-slow-2") { exchange ->
            awaitSlowPage(exchange, contentEntered, contentRelease, "正文慢页二")
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterEach
    fun tearDown() {
        tocRelease.countDown()
        contentRelease.countDown()
        server.stop(0)
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `F09 concurrent window rate is atomic and invalid rate strings degrade to unlimited`() {
        val namespace = "rate-concurrent-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/rate",
            concurrentRate = "3/250"
        )
        val book = Book(bookUrl = "$baseUrl/book/rate").apply { setUserNameSpace(namespace) }

        val bodies = runBlocking {
            withTimeout(5_000) {
                coroutineScope {
                    (1..9).map { index ->
                        async(Dispatchers.Default) {
                            AnalyzeUrl(
                                "$baseUrl/rate?index=$index",
                                source = source,
                                ruleData = book,
                                headerMapF = source.getHeaderMap()
                            ).getStrResponseAwait().body
                        }
                    }.awaitAll()
                }
            }
        }

        assertEquals(List(9) { "ok" }, bodies)
        assertEquals(9, rateHits.get())
        assertTrue(rateMaxActive.get() in 2..3, "窗口内并发度=${rateMaxActive.get()}")

        val invalidRates = listOf("garbage", "2/garbage", "0/50", "-1/100", "2/0")
        val invalidBodies = runBlocking {
            withTimeout(5_000) {
                coroutineScope {
                    invalidRates.flatMapIndexed { rateIndex, rate ->
                        val invalidSource = BookSource(
                            bookSourceUrl = "$baseUrl/source/invalid-$rateIndex",
                            concurrentRate = rate
                        )
                        val invalidBook = Book(
                            bookUrl = "$baseUrl/book/invalid-$rateIndex"
                        ).apply {
                            setUserNameSpace("rate-invalid-${UUID.randomUUID()}")
                        }
                        (1..3).map {
                            async(Dispatchers.Default) {
                                AnalyzeUrl(
                                    "$baseUrl/rate-invalid/$rateIndex/$it",
                                    source = invalidSource,
                                    ruleData = invalidBook,
                                    headerMapF = invalidSource.getHeaderMap()
                                ).getStrResponseAwait().body
                            }
                        }
                    }.awaitAll()
                }
            }
        }
        assertEquals(List(15) { "ok" }, invalidBodies)
        assertEquals(15, invalidRateHits.get())
    }

    @Test
    fun `F13 toc and content concurrent pagination cancel promptly without more work`() {
        val namespace = "cancel-${UUID.randomUUID()}"
        val tocSource = BookSource(
            bookSourceUrl = "$baseUrl/source/cancel-toc",
            ruleToc = TocRule(
                chapterList = "ul#list li",
                chapterName = "a@text",
                chapterUrl = "a@href",
                nextTocUrl = "a.next@href"
            )
        )
        val contentSource = BookSource(
            bookSourceUrl = "$baseUrl/source/cancel-content",
            ruleContent = ContentRule(content = "$.text", nextContentUrl = "$.next")
        )

        runBlocking {
            val tocBook = Book(
                bookUrl = "$baseUrl/book/cancel-toc",
                tocUrl = "$baseUrl/toc-start"
            ).apply { setUserNameSpace("$namespace-toc") }
            val tocJob = launch(Dispatchers.Default) {
                WebBook(tocSource, debugLog = false, userNameSpace = tocBook.getUserNameSpace())
                    .getChapterList(tocBook)
            }
            try {
                assertTrue(tocEntered.await(5, TimeUnit.SECONDS), "目录慢页未并发进入")
                val started = System.nanoTime()
                tocJob.cancelAndJoin()
                val elapsedMs = (System.nanoTime() - started) / 1_000_000
                assertTrue(elapsedMs < 1_500, "目录翻页取消耗时 ${elapsedMs}ms")
                assertTrue(tocJob.isCancelled)
            } finally {
                tocRelease.countDown()
                if (!tocJob.isCompleted) runCatching { tocJob.cancelAndJoin() }
            }

            val contentBook = Book(
                bookUrl = "$baseUrl/book/cancel-content",
                tocUrl = "$baseUrl/content-start"
            ).apply { setUserNameSpace("$namespace-content") }
            val contentJob = launch(Dispatchers.Default) {
                WebBook(contentSource, debugLog = false, userNameSpace = contentBook.getUserNameSpace())
                    .getBookContent(contentBook, contentBookChapter(contentBook.tocUrl))
            }
            try {
                assertTrue(contentEntered.await(5, TimeUnit.SECONDS), "正文慢页未并发进入")
                val started = System.nanoTime()
                contentJob.cancelAndJoin()
                val elapsedMs = (System.nanoTime() - started) / 1_000_000
                assertTrue(elapsedMs < 1_500, "正文翻页取消耗时 ${elapsedMs}ms")
                assertTrue(contentJob.isCancelled)
            } finally {
                contentRelease.countDown()
                if (!contentJob.isCompleted) runCatching { contentJob.cancelAndJoin() }
            }
        }
    }

    @Test
    fun `F20 unsuccessful retry response closes socket while successful body releases keepalive`() {
        assertRetryClosesUnfinishedResponse()
        assertSuccessfulBodyIsConsumedAndConnectionReused()
    }

    private fun assertRetryClosesUnfinishedResponse() {
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 8_000 }
        val acceptCount = AtomicInteger()
        val firstClosed = AtomicBoolean()
        val serverFailure = AtomicReference<Throwable?>()
        val serverThread = thread(start = false, isDaemon = true, name = "r86-retry-close") {
            try {
                listener.accept().use { connection ->
                    acceptCount.incrementAndGet()
                    val reader = connection.getInputStream()
                        .bufferedReader(Charsets.ISO_8859_1)
                    readHttpRequest(reader)
                    val out = connection.getOutputStream()
                    out.write(
                        ("HTTP/1.1 503 Service Unavailable\r\n" +
                            "Content-Type: text/plain\r\n" +
                            "Content-Length: 4096\r\n" +
                            "Connection: keep-alive\r\n\r\n" +
                            "partial")
                            .toByteArray(Charsets.ISO_8859_1)
                    )
                    out.flush()
                    connection.soTimeout = 5_000
                    firstClosed.set(connection.getInputStream().read() == -1)
                }
                listener.accept().use { connection ->
                    acceptCount.incrementAndGet()
                    val reader = connection.getInputStream()
                        .bufferedReader(Charsets.ISO_8859_1)
                    readHttpRequest(reader)
                    writeResponse(connection, 200, "retry-ok", close = true)
                }
            } catch (error: Throwable) {
                serverFailure.set(error)
            }
        }
        serverThread.start()
        try {
            val response = AnalyzeUrl(
                """http://127.0.0.1:${listener.localPort}/retry,{"retry":1}""",
                ruleData = Book(bookUrl = "$baseUrl/book/raw-retry")
            ).getStrResponse()
            assertEquals("retry-ok", response.body)
            serverThread.join(7_000)
            assertNull(serverFailure.get(), serverFailure.get()?.toString())
            assertTrue(firstClosed.get(), "503 未读完的响应体必须先关闭再重试")
            assertEquals(2, acceptCount.get())
        } finally {
            runCatching { listener.close() }
            serverThread.interrupt()
        }
    }

    private fun assertSuccessfulBodyIsConsumedAndConnectionReused() {
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 8_000 }
        val acceptCount = AtomicInteger()
        val requestCount = AtomicInteger()
        val serverFailure = AtomicReference<Throwable?>()
        val serverThread = thread(start = false, isDaemon = true, name = "r86-keepalive") {
            try {
                listener.accept().use { connection ->
                    acceptCount.incrementAndGet()
                    val reader = BufferedReader(
                        InputStreamReader(connection.getInputStream(), Charsets.ISO_8859_1)
                    )
                    connection.soTimeout = 5_000
                    for (index in 1..2) {
                        val firstLine = readHttpRequest(reader)
                        if (firstLine.isNotEmpty()) requestCount.incrementAndGet()
                        writeResponse(connection, 200, "ok$index", close = false)
                    }
                }
            } catch (error: Throwable) {
                serverFailure.set(error)
            }
        }
        serverThread.start()
        try {
            val first = AnalyzeUrl(
                "http://127.0.0.1:${listener.localPort}/first",
                ruleData = Book(bookUrl = "$baseUrl/book/keepalive-1")
            ).getStrResponse()
            val second = AnalyzeUrl(
                "http://127.0.0.1:${listener.localPort}/second",
                ruleData = Book(bookUrl = "$baseUrl/book/keepalive-2")
            ).getStrResponse()
            assertEquals("ok1", first.body)
            assertEquals("ok2", second.body)
            serverThread.join(7_000)
            assertNull(serverFailure.get(), serverFailure.get()?.toString())
            assertEquals(1, acceptCount.get(), "成功响应体读完后应复用同一条 keep-alive 连接")
            assertEquals(2, requestCount.get())
        } finally {
            runCatching { listener.close() }
            serverThread.interrupt()
        }
    }

    private fun readHttpRequest(reader: BufferedReader): String {
        val firstLine = reader.readLine() ?: return ""
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }
        return firstLine
    }

    private fun writeResponse(
        connection: java.net.Socket,
        status: Int,
        body: String,
        close: Boolean
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = if (status == 200) "OK" else "Error"
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: ${if (close) "close" else "keep-alive"}\r\n")
            append("\r\n")
        }
        val out = connection.getOutputStream()
        out.write(headers.toByteArray(Charsets.ISO_8859_1))
        out.write(bytes)
        out.flush()
    }

    private fun awaitSlowPage(
        exchange: HttpExchange,
        entered: CountDownLatch,
        release: CountDownLatch,
        name: String
    ) {
        entered.countDown()
        release.await(6, TimeUnit.SECONDS)
        runCatching {
            if (exchange.requestURI.path.contains("toc")) {
                respondHtml(
                    exchange,
                    "<ul id=\"list\"><li><a href=\"/${name}\">$name</a></li></ul>"
                )
            } else {
                respondJson(exchange, """{"text":"$name","next":""}""")
            }
        }
    }

    private fun contentBookChapter(tocUrl: String) = io.legado.app.data.entities.BookChapter(
        index = 0,
        title = "取消正文",
        url = "$baseUrl/content-start",
        baseUrl = tocUrl
    )

    private fun respondJson(exchange: HttpExchange, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun respondHtml(exchange: HttpExchange, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun respondText(exchange: HttpExchange, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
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
