package io.legado.app.model.analyzeRule

import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.model.webBook.BookContent
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class AnalyzeUrlIntegrationTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var serverExecutor: ExecutorService
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val lastMethod = AtomicReference("")
    private val lastRawQuery = AtomicReference("")
    private val lastBody = AtomicReference("")
    private val lastExtraHeader = AtomicReference("")
    private val lastCookie = AtomicReference("")
    private val retryAttempts = AtomicInteger()
    private val nextChapterRequests = AtomicInteger()
    private val abortedPageRequests = AtomicInteger()
    private val dnsRequests = AtomicInteger()
    private val lastWebviewRequest = AtomicReference<RemoteWebviewRequest?>()
    private val coalesceArrivals = CountDownLatch(2)
    private val coalesceExpired = AtomicInteger()
    private val coalesceLogins = AtomicInteger()

    @BeforeEach
    fun startServer() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        serverExecutor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable).apply { isDaemon = true }
        }
        server.executor = serverExecutor
        server.createContext("/ns-login") { exchange ->
            exchange.responseHeaders.add("Set-Cookie", "nsid=namespaced; Path=/; SameSite=Lax")
            respondHtml(exchange, "ns-ok")
        }
        server.createContext("/coalesce-login") { exchange ->
            coalesceLogins.incrementAndGet()
            exchange.responseHeaders.add("Set-Cookie", "sid=coalesced; Path=/; SameSite=Lax")
            respondHtml(exchange, "LOGIN_OK")
        }
        server.createContext("/coalesce") { exchange ->
            val cookie = exchange.requestHeaders.getFirst("Cookie").orEmpty()
            if (cookie.contains("sid=coalesced")) {
                respondHtml(exchange, "coalesced-ok")
            } else {
                coalesceExpired.incrementAndGet()
                coalesceArrivals.countDown()
                coalesceArrivals.await(5, TimeUnit.SECONDS)
                respondHtml(exchange, "SESSION_EXPIRED")
            }
        }
        server.createContext("/echo") { exchange ->
            val method = exchange.requestMethod
            lastMethod.set(method)
            lastRawQuery.set(exchange.requestURI.rawQuery ?: "")
            lastBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
            lastExtraHeader.set(exchange.requestHeaders.getFirst("X-Extra") ?: "")
            lastCookie.set(exchange.requestHeaders.getFirst("Cookie") ?: "")
            if (method == "HEAD") {
                exchange.responseHeaders.add("X-Method", method)
                exchange.sendResponseHeaders(200, -1)
            } else {
                val bytes = "echo".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.createContext("/dns-check") { exchange ->
            dnsRequests.incrementAndGet()
            val bytes = "dns-ok".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "$baseUrl/redirected?from=redirect")
            exchange.sendResponseHeaders(302, -1)
        }
        server.createContext("/redirected") { exchange ->
            val bytes = "redirected".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/set-cookie") { exchange ->
            exchange.responseHeaders.add(
                "Set-Cookie",
                "sid=abc=digest; Path=/; HttpOnly; SameSite=Lax"
            )
            exchange.responseHeaders.add("Set-Cookie", "theme=dark; Path=/; Max-Age=60")
            val bytes = "set".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/cookie-check") { exchange ->
            lastCookie.set(exchange.requestHeaders.getFirst("Cookie") ?: "")
            val bytes = "checked".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/retry-once") { exchange ->
            if (retryAttempts.incrementAndGet() == 1) {
                exchange.close()
            } else {
                val bytes = "retried".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.createContext("/chapter") { exchange ->
            val bytes = "<html><body><div id='content'>正文第一页</div></body></html>"
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/toc1") { exchange ->
            respondHtml(
                exchange,
                "<ul id='list'><li><a href='/c11'>第一章</a></li>" +
                    "<li><a href='/c12'>第二章</a></li></ul>" +
                    "<a class='next' href='/toc2'>下一页</a>"
            )
        }
        server.createContext("/toc2") { exchange ->
            respondHtml(
                exchange,
                "<ul id='list'><li><a href='/c12'>重复章</a></li>" +
                    "<li><a href='/c13'>第三章</a></li></ul>"
            )
        }
        server.createContext("/content1") { exchange ->
            respondHtml(
                exchange,
                "<div id='content'>第一页广告</div>" +
                    "<a class='next' href='/content2'>下一页</a>"
            )
        }
        server.createContext("/content2") { exchange ->
            respondHtml(
                exchange,
                "<div id='content'>第二页广告</div>" +
                    "<a class='next' href='/chapter-next'>下一章</a>"
            )
        }
        server.createContext("/content-multi") { exchange ->
            respondHtml(
                exchange,
                "<div id='content'>主页面</div>" +
                    "<a class='left' href='/content-extra2'>二</a>" +
                    "<a class='right' href='/content-extra3'>三</a>"
            )
        }
        server.createContext("/content-extra2") { exchange ->
            respondHtml(exchange, "<div id='content'>分页二</div>")
        }
        server.createContext("/content-extra3") { exchange ->
            respondHtml(exchange, "<div id='content'>分页三</div>")
        }
        server.createContext("/content-abort-page") { exchange ->
            abortedPageRequests.incrementAndGet()
            exchange.close()
        }
        server.createContext("/content-serial-second") { exchange ->
            respondHtml(
                exchange,
                "<div id='content'>串行成功页</div>" +
                    "<a class='next' href='/content-serial-abort'>下一页</a>"
            )
        }
        server.createContext("/content-serial-abort") { exchange ->
            abortedPageRequests.incrementAndGet()
            exchange.close()
        }
        server.createContext("/chapter-next") { exchange ->
            nextChapterRequests.incrementAndGet()
            respondHtml(exchange, "<div id='content'>不应抓取</div>")
        }
        server.createContext("/chapter-next-multi") { exchange ->
            nextChapterRequests.incrementAndGet()
            respondHtml(exchange, "<div id='content'>多链接不应抓取</div>")
        }
        server.createContext("/fail-close") { exchange ->
            exchange.close()
        }
        server.createContext("/slow") { exchange ->
            val delayMs = exchange.requestURI.rawQuery
                ?.substringAfter("ms=", "")
                ?.toLongOrNull()
                ?.coerceIn(0L, 2_000L)
                ?: 0L
            Thread.sleep(delayMs)
            respondHtml(exchange, "slow")
        }
        server.createContext("/login-recovered") { exchange ->
            respondHtml(
                exchange,
                "<div class='item'><a class='title' href='$baseUrl/recovered-book'>恢复书</a>" +
                    "<span class='author'>恢复作者</span></div>" +
                    "<div id='info'><h1 class='name'>恢复详情</h1>" +
                    "<span class='author'>恢复作者</span></div>" +
                    "<ul id='toc'><li><a href='$baseUrl/recovered-chapter'>恢复第一章</a></li></ul>" +
                    "<div id='content'>恢复正文</div>"
            )
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
        serverExecutor.shutdownNow()
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `GET query encodes keys values and equals signs while preserving encoded octets`() {
        val url = "$baseUrl/echo?q=中文&tag=a=b&keep=%E4%B8%AD,{\"charset\":\"UTF-8\"}"
        val response = AnalyzeUrl(url, source = source(), ruleData = book()).getStrResponse()

        assertEquals("echo", response.body)
        assertEquals(
            "q=%E4%B8%AD%E6%96%87&tag=a%3Db&keep=%E4%B8%AD",
            lastRawQuery.get()
        )
    }

    @Test
    fun `POST form carries headers and encoded body`() {
        val url = "$baseUrl/echo,{\"method\":\"POST\",\"charset\":\"UTF-8\"," +
            "\"headers\":{\"X-Extra\":\"present\"},\"body\":\"q=中文&tag=a=b\"}"
        val response = AnalyzeUrl(url, source = source(), ruleData = book()).getStrResponse()

        assertEquals("echo", response.body)
        assertEquals("POST", lastMethod.get())
        assertEquals("present", lastExtraHeader.get())
        assertEquals("q=%E4%B8%AD%E6%96%87&tag=a%3Db", lastBody.get())
    }

    @Test
    fun `duplicate query keys and original order are preserved for GET and POST forms`() {
        val getResponse = AnalyzeUrl(
            "$baseUrl/echo?a=1&b=two&a=3&a=4",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("echo", getResponse.body)
        assertEquals("a=1&b=two&a=3&a=4", lastRawQuery.get())

        val postResponse = AnalyzeUrl(
            "$baseUrl/echo,{\"method\":\"POST\",\"charset\":\"UTF-8\"," +
                "\"body\":\"a=1&b=two&a=3&a=4\"}",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("echo", postResponse.body)
        assertEquals("a=1&b=two&a=3&a=4", lastBody.get())
    }

    @Test
    fun `bodyJs transforms the response and extended URL options are parsed`() {
        val analyzeUrl = AnalyzeUrl(
            "$baseUrl/echo," +
                "{\"bodyJs\":\"result.toUpperCase()\"," +
                "\"serverID\":42," +
                "\"origin\":\"fixture-source\"," +
                "\"webViewDelayTime\":\"250\"," +
                "\"dnsIp\":\"127.0.0.1\"}",
            source = source(),
            ruleData = book()
        )

        assertEquals("ECHO", analyzeUrl.getStrResponse().body)
        assertEquals(42L, analyzeUrl.serverID)
        assertEquals("fixture-source", analyzeUrl.origin)
        assertEquals(250L, analyzeUrl.webViewDelayTime)
    }

    @Test
    fun `invalid server id and WebView delay do not discard the URL options`() {
        val analyzeUrl = AnalyzeUrl(
            "$baseUrl/echo," +
                "{\"serverID\":\"not-a-number\"," +
                "\"webViewDelayTime\":\"later\"," +
                "\"bodyJs\":\"result + '-ok'\"}",
            source = source(),
            ruleData = book()
        )

        assertEquals("echo-ok", analyzeUrl.getStrResponse().body)
        assertNull(analyzeUrl.serverID)
        assertEquals(0L, analyzeUrl.webViewDelayTime)
    }

    @Test
    fun `dnsIp overrides target resolution and invalid values fall back safely`() {
        val customHost = "reader-dns-fixture.test:${server.address.port}"
        val overridden = AnalyzeUrl(
            "http://$customHost/dns-check,{\"dnsIp\":\"127.0.0.1\"}",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("dns-ok", overridden.body)
        assertEquals(1, dnsRequests.get())

        val invalidDns = AnalyzeUrl(
            "$baseUrl/dns-check,{\"dnsIp\":\"not-a-valid-host !!!\"}",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("dns-ok", invalidDns.body)
        assertEquals(2, dnsRequests.get())
    }

    @Test
    fun `WebView request carries delay and js source options through the adapter`() {
        val analyzeUrl = AnalyzeUrl(
            "$baseUrl/echo,{\"webView\":true,\"webViewDelayTime\":250}",
            source = source(),
            ruleData = book()
        )

        val response = analyzeUrl.getStrResponse(
            jsStr = "return document.body.innerText",
            sourceRegex = "api/book/.*",
            useWebView = true
        )

        assertEquals("webview-body", response.body)
        val request = lastWebviewRequest.get()
        assertNotNull(request)
        assertEquals(250L, request!!.delayTime)
        assertEquals("return document.body.innerText", request.javaScript)
        assertEquals("api/book/.*", request.sourceRegex)
        assertTrue(request.post.not())
    }

    @Test
    fun `HEAD option is sent as HEAD and redirect exposes final URL`() {
        val head = AnalyzeUrl(
            "$baseUrl/echo,{\"method\":\"HEAD\",\"webView\":true}",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("HEAD", head.raw().request.method)
        assertEquals("HEAD", lastMethod.get())

        val redirect = AnalyzeUrl(
            "$baseUrl/redirect",
            source = source(),
            ruleData = book()
        ).getStrResponse()
        assertEquals("redirected", redirect.body)
        assertEquals("$baseUrl/redirected?from=redirect", redirect.getUrl())
    }

    @Test
    fun `transport failure is retried when retry option is positive`() {
        val attemptCount = AtomicInteger()
        val url = "$baseUrl/retry-once,{\"retry\":1}"

        // A server that closes a request without sending headers is an IOException on
        // the first attempt. The second stub context answers normally.
        assertDoesNotThrow {
            attemptCount.incrementAndGet()
            val response = AnalyzeUrl(url, source = source(), ruleData = book()).getStrResponse()
            assertEquals("retried", response.body)
        }
        assertEquals(2, retryAttempts.get())
        assertEquals(1, attemptCount.get())
    }

    @Test
    fun `enabled cookie jar sends only cookie pairs across requests`() {
        val ns = "cookie-test-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/${UUID.randomUUID()}",
            enabledCookieJar = true
        ).apply { setUserNameSpace(ns) }
        val book = Book().apply { setUserNameSpace(ns) }

        val setResponse = AnalyzeUrl(
            "$baseUrl/set-cookie",
            source = source,
            ruleData = book
        ).getStrResponse()
        assertEquals("set", setResponse.body)

        val checkResponse = AnalyzeUrl(
            "$baseUrl/cookie-check",
            source = source,
            ruleData = book
        ).getStrResponse()
        assertEquals("checked", checkResponse.body)

        val cookie = lastCookie.get()
        assertTrue(cookie.contains("sid=abc=digest"), "missing sid: $cookie")
        assertTrue(cookie.contains("theme=dark"), "missing theme: $cookie")
        assertFalse(cookie.contains("Path", ignoreCase = true), "attributes leaked: $cookie")
        assertFalse(cookie.contains("HttpOnly", ignoreCase = true), "attributes leaked: $cookie")
        assertFalse(cookie.contains("SameSite", ignoreCase = true), "attributes leaked: $cookie")
    }

    @Test
    fun `rate window waits automatically and succeeds`() {
        val source = source(rate = "1/260")
        val subject = book()
        val analyzeUrl = AnalyzeUrl("$baseUrl/echo?n=1", source = source, ruleData = subject)

        assertEquals("echo", analyzeUrl.getStrResponse().body)
        val startedAt = System.nanoTime()
        val second = AnalyzeUrl(
            "$baseUrl/echo?n=2",
            source = source,
            ruleData = subject
        ).getStrResponse()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        assertEquals("echo", second.body)
        assertTrue(elapsedMs >= 170L, "expected automatic rate wait, elapsed=$elapsedMs ms")
    }

    @Test
    fun `concurrency rate records are isolated by user namespace`() {
        val source = source(rate = "1/2000")
        val userA = book().apply { setUserNameSpace("rate-a-${UUID.randomUUID()}") }
        val userB = book().apply { setUserNameSpace("rate-b-${UUID.randomUUID()}") }

        assertEquals(
            "echo",
            AnalyzeUrl("$baseUrl/echo?u=a1", source = source, ruleData = userA)
                .getStrResponse().body
        )
        val startedAt = System.nanoTime()
        val otherUser = AnalyzeUrl(
            "$baseUrl/echo?u=b1",
            source = source,
            ruleData = userB
        ).getStrResponse()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        assertEquals("echo", otherUser.body)
        assertTrue(
            elapsedMs < 1_000L,
            "different namespace inherited rate window, elapsed=$elapsedMs ms"
        )
    }

    @Test
    fun `failed request releases minimum interval limiter after waiting`() {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use {
            it.localPort
        }
        val source = source(rate = "80")
        val subject = book()
        val failed = AnalyzeUrl(
            "http://127.0.0.1:$closedPort/unreachable",
            source = source,
            ruleData = subject
        )
        assertThrows(IOException::class.java) {
            failed.getStrResponse()
        }

        Thread.sleep(120)

        val recovered = runBlocking {
            withTimeout(1_500L) {
                AnalyzeUrl(
                    "$baseUrl/echo?recovered=1",
                    source = source,
                    ruleData = subject
                ).getStrResponseAwait()
            }
        }
        assertEquals("echo", recovered.body)
    }

    @Test
    fun `rate window count survives an in-memory cache reload`() {
        val source = source(rate = "2/420")
        val subject = book()
        repeat(2) { index ->
            assertEquals(
                "echo",
                AnalyzeUrl(
                    "$baseUrl/echo?persistedWindow=$index",
                    source = source,
                    ruleData = subject
                ).getStrResponse().body
            )
        }

        AnalyzeUrl.clearConcurrentRateMemoryForTests()
        val startedAt = System.nanoTime()
        val third = AnalyzeUrl(
            "$baseUrl/echo?persistedWindow=2",
            source = source,
            ruleData = subject
        ).getStrResponse()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        assertEquals("echo", third.body)
        assertTrue(elapsedMs >= 260L, "persisted window count was lost, elapsed=$elapsedMs ms")
    }

    @Test
    fun `minimum interval state survives an in-memory cache reload`() {
        val source = source(rate = "850")
        val subject = book()
        assertEquals(
            "echo",
            AnalyzeUrl("$baseUrl/echo?persistedInterval=0", source = source, ruleData = subject)
                .getStrResponse().body
        )

        AnalyzeUrl.clearConcurrentRateMemoryForTests()
        val startedAt = System.nanoTime()
        val second = AnalyzeUrl(
            "$baseUrl/echo?persistedInterval=1",
            source = source,
            ruleData = subject
        ).getStrResponse()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        assertEquals("echo", second.body)
        assertTrue(
            elapsedMs >= 500L,
            "persisted minimum interval was lost, elapsed=$elapsedMs ms"
        )
    }

    @Test
    fun `waiting for a rate slot remains cancellable`() {
        val source = source(rate = "1/700")
        val subject = book()
        assertEquals(
            "echo",
            AnalyzeUrl("$baseUrl/echo?cancelRate=0", source = source, ruleData = subject)
                .getStrResponse().body
        )

        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking {
                withTimeout(140L) {
                    AnalyzeUrl(
                        "$baseUrl/echo?cancelRate=1",
                        source = source,
                        ruleData = subject
                    ).getStrResponseAwait()
                }
            }
        }
    }

    @Test
    fun `successful response records elapsed call time`() {
        val response = AnalyzeUrl(
            "$baseUrl/slow?ms=120",
            source = source(),
            ruleData = book()
        ).getStrResponse()

        assertEquals("slow", response.body)
        assertTrue(
            response.callTime >= 80,
            "expected measured network duration, callTime=${response.callTime}"
        )
        assertEquals(response.callTime, response.callTime())
    }

    @Test
    fun `isTest classifies a refused connection without throwing`() {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use {
            it.localPort
        }
        val response = AnalyzeUrl(
            "http://127.0.0.1:$closedPort/unreachable",
            source = source(),
            ruleData = book()
        ).getStrResponse(useWebView = false, isTest = true)

        assertEquals(StrResponse.ERROR_CONNECT, response.callTime)
        assertFalse(response.body.isNullOrBlank())
    }

    @Test
    fun `chapter fetch runs loginCheckJs and accepts a returned Java response`() {
        val ns = "content-login-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = baseUrl,
            bookSourceName = "local-fixture",
            loginCheckJs = "java.put('loginChecked', 'yes'); result",
            ruleContent = ContentRule(content = "div#content@text")
        ).apply { setUserNameSpace(ns) }
        val book = Book(
            name = "测试书",
            bookUrl = "$baseUrl/book",
            tocUrl = "$baseUrl/book"
        ).apply { setUserNameSpace(ns) }
        val chapter = BookChapter(
            url = "$baseUrl/chapter",
            title = "第一章",
            bookUrl = book.bookUrl
        ).apply { setUserNameSpace(ns) }

        val content = runBlocking {
            WebBook(
                source,
                debugLog = false,
                userNameSpace = ns
            ).getBookContent(book, chapter)
        }

        assertEquals("正文第一页", content.trim())
        assertEquals("yes", chapter.getVariable("loginChecked"))
    }

    @Test
    fun `java connect inherits caller user namespace for cookies`() {
        val ns = "nested-namespace-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/ns-source",
            bookSourceName = "nested-namespace-source",
            enabledCookieJar = true
        ).apply { setUserNameSpace(ns) }
        val book = Book().apply { setUserNameSpace(ns) }
        AnalyzeUrl(
            "$baseUrl/ns-login",
            source = source,
            ruleData = book
        ).evalJS("java.connect('$baseUrl/ns-login'); 'done'", null)

        val bucket = "${NetworkUtils.getSubDomain(source.bookSourceUrl)}_cookieJar"
        val namespaced = CookieStore(ns).getStoredCookies(bucket)
        assertTrue(namespaced.any { it.name == "nsid" && it.value == "namespaced" })
        val leaked = CookieStore("unknow").getStoredCookies(bucket)
        assertTrue(leaked.none { it.name == "nsid" })
    }

    @Test
    fun `concurrent expired requests coalesce loginCheckJs recovery`() {
        val ns = "coalesce-${UUID.randomUUID()}"
        val sourceUrl = "$baseUrl/coalesce-source/${UUID.randomUUID()}"
        val loginJs = "var body=String(result.body()); " +
            "if(body.indexOf('SESSION_EXPIRED')>=0){" +
            "var login=java.connect('$baseUrl/coalesce-login'); " +
            "if(String(login.body()).indexOf('LOGIN_OK')<0) throw new Error('login failed'); " +
            "result=java.connect(result.url()); } result"
        fun webBook(): WebBook {
            val source = BookSource(
                bookSourceUrl = sourceUrl,
                bookSourceName = "coalesce-source",
                enabledCookieJar = true,
                searchUrl = "$baseUrl/coalesce?key={{key}}",
                loginCheckJs = loginJs,
                ruleSearch = SearchRule(bookList = "li.book")
            ).apply { setUserNameSpace(ns) }
            return WebBook(source, debugLog = false, userNameSpace = ns)
        }

        val results = runBlocking {
            listOf(
                async(Dispatchers.IO) { webBook().searchBook("a") },
                async(Dispatchers.IO) { webBook().searchBook("b") }
            ).awaitAll()
        }
        assertEquals(2, results.size)
        assertEquals(2, coalesceExpired.get())
        assertEquals(1, coalesceLogins.get())
    }

    @Test
    fun `all webBook entrypoints recover through loginCheckJs with a 500 error response`() {
        val ns = "login-recover-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/${UUID.randomUUID()}",
            bookSourceName = "login-recover-fixture",
            searchUrl = "$baseUrl/fail-close?key={{key}}",
            exploreUrl = "$baseUrl/fail-close",
            loginCheckJs = "if (result.code() == 500) { result = java.connect('$baseUrl/login-recovered') }; result",
            ruleSearch = SearchRule(
                bookList = "div.item",
                name = "a.title@text",
                author = "span.author@text",
                bookUrl = "a.title@href"
            ),
            ruleExplore = ExploreRule(
                bookList = "div.item",
                name = "a.title@text",
                author = "span.author@text",
                bookUrl = "a.title@href"
            ),
            ruleBookInfo = BookInfoRule(
                name = "h1.name@text",
                author = "#info span.author@text"
            ),
            ruleToc = TocRule(
                chapterList = "ul#toc li",
                chapterName = "a@text",
                chapterUrl = "a@href"
            ),
            ruleContent = ContentRule(content = "div#content@text")
        ).apply { setUserNameSpace(ns) }
        val webBook = WebBook(source, debugLog = false, userNameSpace = ns)

        val search = runBlocking { webBook.searchBook("恢复") }
        assertEquals(1, search.size)
        assertEquals("恢复书", search.single().name)
        assertEquals("恢复作者", search.single().author)
        assertTrue(search.single().bookUrl.endsWith("/recovered-book"))

        val explore = runBlocking { webBook.exploreBook("$baseUrl/fail-close") }
        assertEquals(1, explore.size)
        assertEquals("恢复书", explore.single().name)

        val infoBook = Book(
            bookUrl = "$baseUrl/fail-close",
            tocUrl = "$baseUrl/fail-close"
        ).apply { setUserNameSpace(ns) }
        val info = runBlocking { webBook.getBookInfo(infoBook) }
        assertEquals("恢复详情", info.name)
        assertEquals("恢复作者", info.author)

        val tocBook = Book(
            bookUrl = "$baseUrl/fail-close",
            tocUrl = "$baseUrl/fail-close"
        ).apply { setUserNameSpace(ns) }
        val chapters = runBlocking { webBook.getChapterList(tocBook) }
        assertEquals(1, chapters.size)
        assertEquals("恢复第一章", chapters.single().title)
        assertTrue(chapters.single().url.endsWith("/recovered-chapter"))

        val contentBook = Book(
            bookUrl = "$baseUrl/fail-close",
            tocUrl = "$baseUrl/fail-close"
        ).apply { setUserNameSpace(ns) }
        val chapter = BookChapter(
            url = "$baseUrl/fail-close",
            title = "恢复章",
            bookUrl = contentBook.bookUrl
        ).apply { setUserNameSpace(ns) }
        val content = runBlocking { webBook.getBookContent(contentBook, chapter) }
        assertTrue(content.contains("恢复正文"), content)
    }

    @Test
    fun `loginCheckJs receives a 500 error response and cannot hide the original failure by returning it`() {
        val ns = "login-error-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/${UUID.randomUUID()}",
            bookSourceName = "login-error-fixture",
            loginCheckJs = "java.put('loginErrCode', String(result.code())); " +
                "java.put('loginErrBody', result.body()); result",
            ruleContent = ContentRule(content = "div#content@text")
        ).apply { setUserNameSpace(ns) }
        val book = Book(
            bookUrl = "$baseUrl/fail-close",
            tocUrl = "$baseUrl/fail-close"
        ).apply { setUserNameSpace(ns) }
        val chapter = BookChapter(
            url = "$baseUrl/fail-close",
            title = "错误章",
            bookUrl = book.bookUrl
        ).apply { setUserNameSpace(ns) }

        assertThrows(IOException::class.java) {
            runBlocking {
                WebBook(source, debugLog = false, userNameSpace = ns)
                    .getBookContent(book, chapter)
            }
        }
        assertEquals("500", chapter.getVariable("loginErrCode"))
        val errorBody = chapter.getVariable("loginErrBody").orEmpty()
        assertTrue(errorBody.length > 20, errorBody)
        assertTrue(errorBody.contains("Exception") || errorBody.contains("IOException"), errorBody)
    }

    @Test
    fun `toc pagination follows next links merges pages and removes duplicates`() {
        val ns = "toc-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = baseUrl,
            bookSourceName = "toc-fixture",
            ruleToc = TocRule(
                chapterList = "ul#list li",
                chapterName = "a@text",
                chapterUrl = "a@href",
                nextTocUrl = "a.next@href"
            )
        ).apply { setUserNameSpace(ns) }
        val book = Book(
            name = "目录测试",
            bookUrl = "$baseUrl/book",
            tocUrl = "$baseUrl/toc1"
        ).apply { setUserNameSpace(ns) }

        val chapters = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = ns).getChapterList(book)
        }

        assertEquals(3, chapters.size)
        assertEquals("第一章", chapters.first().title)
        assertEquals("第三章", chapters.last().title)
        assertEquals(listOf("/c11", "/c12", "/c13"), chapters.map { it.url })
        assertEquals(listOf(0, 1, 2), chapters.map { it.index })
        assertEquals(3, book.totalChapterNum)
    }

    @Test
    fun `content pagination splices pages applies replace rule and stops at next chapter`() {
        val source = BookSource(
            bookSourceUrl = baseUrl,
            bookSourceName = "content-fixture",
            ruleContent = ContentRule(
                content = "div#content@text",
                nextContentUrl = "a.next@href",
                replaceRegex = "##广告##"
            )
        )
        val book = Book(bookUrl = "$baseUrl/book", tocUrl = "$baseUrl/book")
        val chapter = BookChapter(url = "$baseUrl/content1", title = "第一章")

        val content = runBlocking {
            BookContent.analyzeContent(
                body = "<div id='content'>第一页广告</div><a class='next' href='/content2'>下一页</a>",
                book = book,
                bookChapter = chapter,
                bookSource = source,
                baseUrl = "$baseUrl/content1",
                redirectUrl = "$baseUrl/content1",
                nextChapterUrl = "$baseUrl/chapter-next"
            )
        }

        assertTrue(content.contains("第一页"), content)
        assertTrue(content.contains("第二页"), content)
        assertTrue(content.indexOf("第一页") < content.indexOf("第二页"), content)
        assertFalse(content.contains("广告"), content)
        assertEquals(0, nextChapterRequests.get())
    }

    @Test
    fun `multiple content pages are fetched concurrently and appended in rule order`() {
        val source = BookSource(
            bookSourceUrl = baseUrl,
            bookSourceName = "content-multi-fixture",
            ruleContent = ContentRule(
                content = "div#content@text",
                nextContentUrl = "a.left@href&&a.right@href"
            )
        )
        val body = "<div id='content'>主页面</div>" +
            "<a class='left' href='/content-extra2'>二</a>" +
            "<a class='right' href='/content-extra3'>三</a>"

        val content = runBlocking {
            BookContent.analyzeContent(
                body = body,
                book = Book(bookUrl = "$baseUrl/book", tocUrl = "$baseUrl/content-multi"),
                bookChapter = BookChapter(url = "$baseUrl/content-multi", title = "章"),
                bookSource = source,
                baseUrl = "$baseUrl/content-multi",
                redirectUrl = "$baseUrl/content-multi"
            )
        }

        assertTrue(content.indexOf("主页面") < content.indexOf("分页二"), content)
        assertTrue(content.indexOf("分页二") < content.indexOf("分页三"), content)
    }

    @Test
    fun `serial content pagination keeps prior pages when a later page fails`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/${UUID.randomUUID()}",
            bookSourceName = "serial-failure",
            ruleContent = ContentRule(
                content = "div#content@text",
                nextContentUrl = "a.next@href"
            )
        )
        val body = "<div id='content'>串行首页</div>" +
            "<a class='next' href='/content-serial-second'>下一页</a>"

        val result = runCatching {
            runBlocking {
                BookContent.analyzeContent(
                    body = body,
                    book = Book(bookUrl = "$baseUrl/book", tocUrl = "$baseUrl/content-serial-start"),
                    bookChapter = BookChapter(url = "$baseUrl/content-serial-start", title = "章"),
                    bookSource = source,
                    baseUrl = "$baseUrl/content-serial-start",
                    redirectUrl = "$baseUrl/content-serial-start"
                )
            }
        }

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        val content = result.getOrThrow()
        assertTrue(content.contains("串行首页"), content)
        assertTrue(content.contains("串行成功页"), content)
        assertTrue(content.indexOf("串行首页") < content.indexOf("串行成功页"), content)
        assertTrue(abortedPageRequests.get() >= 1, content)
    }

    @Test
    fun `concurrent content pagination skips failed pages and filters next chapter links`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/${UUID.randomUUID()}",
            bookSourceName = "multi-failure",
            ruleContent = ContentRule(
                content = "div#content@text",
                nextContentUrl = "a.page@href&&a.next@href"
            )
        )
        val body = "<div id='content'>并发首页</div>" +
            "<a class='page' href='/content-extra2'>成功二</a>" +
            "<a class='page' href='/content-abort-page'>失败页</a>" +
            "<a class='page' href='/content-extra3'>成功三</a>" +
            "<a class='next' href='/chapter-next-multi'>下一章</a>"

        val result = runCatching {
            runBlocking {
                BookContent.analyzeContent(
                    body = body,
                    book = Book(bookUrl = "$baseUrl/book", tocUrl = "$baseUrl/content-multi-next"),
                    bookChapter = BookChapter(url = "$baseUrl/content-multi-next", title = "章"),
                    bookSource = source,
                    baseUrl = "$baseUrl/content-multi-next",
                    redirectUrl = "$baseUrl/content-multi-next",
                    nextChapterUrl = "$baseUrl/chapter-next-multi"
                )
            }
        }

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        val content = result.getOrThrow()
        assertTrue(content.contains("并发首页"), content)
        assertTrue(content.contains("分页二"), content)
        assertTrue(content.contains("分页三"), content)
        assertTrue(content.indexOf("并发首页") < content.indexOf("分页二"), content)
        assertTrue(content.indexOf("分页二") < content.indexOf("分页三"), content)
        assertFalse(content.contains("多链接不应抓取"), content)
        assertTrue(abortedPageRequests.get() >= 1, content)
        assertEquals(0, nextChapterRequests.get())
    }

    private fun source(rate: String? = null): BookSource = BookSource(
        bookSourceUrl = "$baseUrl/source/${UUID.randomUUID()}",
        concurrentRate = rate
    )

    private fun book(): Book = Book().apply {
        setUserNameSpace("url-integration-${UUID.randomUUID()}")
    }

    private fun assertDoesNotThrow(block: () -> Unit) = runCatching(block).getOrThrow()

    private fun respondHtml(exchange: com.sun.net.httpserver.HttpExchange, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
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
        ): StrResponse? {
            lastWebviewRequest.set(request)
            return StrResponse(request.url ?: "", "webview-body")
        }
    }
}
