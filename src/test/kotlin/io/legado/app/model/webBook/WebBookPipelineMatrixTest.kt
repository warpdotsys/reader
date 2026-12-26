package io.legado.app.model.webBook

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.exception.ContentEmptyException
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.BookHelp
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.runBlocking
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 引擎矩阵 D 类的端到端回归：列表、详情、目录、正文分页及逐页重试。
 *
 * 所有网络夹具都走真实 AnalyzeUrl/OkHttp 请求，不通过 mock 绕过规则求值。
 */
class WebBookPipelineMatrixTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    private val d01Query = AtomicReference("")
    private val d12Active = AtomicInteger()
    private val d12MaxActive = AtomicInteger()
    private val d12Ready = CountDownLatch(2)

    @BeforeEach
    fun startServer() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        executor = Executors.newCachedThreadPool()
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.executor = executor
        server.createContext("/") { exchange ->
            handleRequest(exchange)
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `D01 search list parses every field resolves urls and deduplicates books`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d01",
            bookSourceName = "D01 搜索",
            searchUrl = "$baseUrl/d01/search?key={{key}}&page=<1,2>",
            ruleSearch = SearchRule(
                bookList = "$.items",
                name = "$.name",
                author = "$.author",
                bookUrl = "$.url",
                coverUrl = "$.cover",
                kind = "$.tags",
                wordCount = "$.words",
                lastChapter = "$.latest",
                intro = "$.intro"
            )
        )
        val namespace = "d01-${UUID.randomUUID()}"

        val books = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = namespace)
                .searchBook("皇明", page = 2)
        }

        assertEquals(2, books.size, books.joinToString { it.name })
        assertTrue(d01Query.get().contains("key="))
        assertTrue(d01Query.get().contains("page=2"))
        val first = books[0]
        assertEquals("皇明", first.name)
        assertEquals("作者甲", first.author)
        assertEquals("$baseUrl/book/1", first.bookUrl)
        assertEquals("$baseUrl/cover/1.jpg", first.coverUrl)
        assertEquals("历史,冒险", first.kind)
        assertEquals("12.3万字", first.wordCount)
        assertEquals("第一百章", first.latestChapterTitle)
        assertTrue(first.intro.orEmpty().contains("简介"))
        assertTrue(first.intro.orEmpty().contains("第二行"))
        assertFalse(first.intro.orEmpty().contains("<p>"))
        assertEquals("$baseUrl/source/d01", first.origin)
        assertEquals("D01 搜索", first.originName)
        assertEquals(namespace, first.getUserNameSpace())
        assertEquals("$baseUrl/book/2", books[1].bookUrl)
    }

    @Test
    fun `D02 explore uses explore rules ignores search-only pattern and falls back to search rules`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d02",
            bookSourceName = "D02 发现",
            bookUrlPattern = ".*/book/.*",
            ruleExplore = ExploreRule(
                bookList = "$.items",
                name = "$.name",
                author = "$.author",
                bookUrl = "$.url",
                coverUrl = "$.cover"
            ),
            ruleSearch = SearchRule(
                bookList = "$.items",
                name = "$.name",
                author = "$.author",
                bookUrl = "$.url"
            )
        )

        val explore = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = "d02-${UUID.randomUUID()}")
                .exploreBook("$baseUrl/book/explore", page = 1)
        }
        val fallback = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = "d02-fallback-${UUID.randomUUID()}")
                .exploreBook("$baseUrl/book/explore-fallback", page = 1)
        }

        assertEquals(listOf("探索甲", "探索乙"), explore.map { it.name })
        assertEquals(
            listOf("$baseUrl/book/explore-a", "$baseUrl/book/explore-b"),
            explore.map { it.bookUrl }
        )
        assertEquals("$baseUrl/cover/explore-a.jpg", explore.first().coverUrl)
        assertEquals(listOf("搜索规则回退"), fallback.map { it.name })
        assertEquals("$baseUrl/book/fallback-a", fallback.single().bookUrl)
    }

    @Test
    fun `D03 redirected search detail keeps final detail url through bookUrlPattern`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d03",
            bookSourceName = "D03 直达",
            searchUrl = "$baseUrl/d03/search-direct?q={{key}}",
            bookUrlPattern = ".*/book/\\d+$",
            ruleBookInfo = BookInfoRule(
                name = "h1@text",
                author = ".author@text",
                intro = ".intro@text",
                tocUrl = "a.toc@href"
            )
        )

        val books = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = "d03-${UUID.randomUUID()}")
                .searchBook("直达")
        }

        assertEquals(1, books.size)
        val book = books.single()
        assertEquals("$baseUrl/book/42", book.bookUrl)
        assertEquals("$baseUrl/book/42", book.tocUrl)
        assertEquals("直达书", book.name)
        assertEquals("作者乙", book.author)
        assertEquals("直达简介", book.intro)
        assertEquals(1, hits["/d03/search-direct"]?.get())
        assertEquals(1, hits["/book/42"]?.get())
    }

    @Test
    fun `D04 empty list rule without pattern falls back to parsing current detail page`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d04",
            searchUrl = "$baseUrl/d04/detail?q={{key}}",
            ruleSearch = SearchRule(bookList = ".never-exists"),
            ruleBookInfo = BookInfoRule(
                name = "h1@text",
                author = ".author@text",
                lastChapter = ".latest@text"
            )
        )

        val books = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = "d04-${UUID.randomUUID()}")
                .searchBook("详情")
        }

        assertEquals(1, books.size)
        val book = books.single()
        assertEquals("空列表详情", book.name)
        assertEquals("页内作者", book.author)
        assertEquals("最终章", book.latestChapterTitle)
        val expectedDetailUrl = "$baseUrl/d04/detail?q=%E8%AF%A6%E6%83%85"
        assertEquals(expectedDetailUrl, book.bookUrl)
        assertEquals(expectedDetailUrl, book.tocUrl)
    }

    @Test
    fun `D05 list plus minus controls preserve source or reversed order`() {
        val body = """
            <div class="row"><a href="/a">甲</a></div>
            <div class="row"><a href="/b">乙</a></div>
            <div class="row"><a href="/c">丙</a></div>
        """.trimIndent()

        fun names(prefix: String): List<String> = runBlocking {
            val namespace = "d05-${UUID.randomUUID()}"
            val source = BookSource(
                bookSourceUrl = "$baseUrl/source/d05-$prefix",
                ruleSearch = SearchRule(
                    bookList = prefix + ".row",
                    name = "a@text",
                    bookUrl = "a@href"
                )
            )
            val variableBook = SearchBook().apply { setUserNameSpace(namespace) }
            val analyzeUrl = AnalyzeUrl(
                mUrl = "$baseUrl/d05/list",
                source = source,
                ruleData = variableBook,
                headerMapF = null
            )
            BookList.analyzeBookList(
                body,
                source,
                analyzeUrl,
                "$baseUrl/d05/list",
                variableBook,
                isSearch = true
            ).map { it.name }
        }

        assertEquals(listOf("甲", "乙", "丙"), names("+"))
        assertEquals(listOf("甲", "乙", "丙"), names(""))
        assertEquals(listOf("丙", "乙", "甲"), names("-"))
    }

    @Test
    fun `D06 detail init narrows parse root and ignores blank init`() {
        val body = """
            <div class="decoy"><h1 class="name">错误书名</h1><span class="author">错误作者</span></div>
            <section id="root">
              <h1 class="name">正确书名</h1>
              <span class="author">正确作者</span>
              <img class="cover" src="/cover/d06.jpg">
              <a class="toc" href="/toc/d06">目录</a>
            </section>
        """.trimIndent()
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d06",
            ruleBookInfo = BookInfoRule(
                init = "section#root",
                name = "h1.name@text",
                author = ".author@text",
                coverUrl = "img.cover@src",
                tocUrl = "a.toc@href"
            )
        )
        val book = Book(bookUrl = "$baseUrl/d06/detail").apply {
            setUserNameSpace("d06-${UUID.randomUUID()}")
        }

        runBlocking {
            BookInfo.analyzeBookInfo(
                book,
                body,
                source,
                "$baseUrl/d06/detail",
                "$baseUrl/d06/detail",
                canReName = false
            )
        }

        assertEquals("正确书名", book.name)
        assertEquals("正确作者", book.author)
        assertEquals("$baseUrl/cover/d06.jpg", book.coverUrl)
        assertEquals("$baseUrl/toc/d06", book.tocUrl)

        val blankInitSource = BookSource(
            bookSourceUrl = "$baseUrl/source/d06-blank",
            ruleBookInfo = BookInfoRule(init = "   ", name = "h1@text")
        )
        val blankInitBook = Book(bookUrl = "$baseUrl/d06/flat").apply {
            setUserNameSpace("d06-blank-${UUID.randomUUID()}")
        }
        runBlocking {
            BookInfo.analyzeBookInfo(
                blankInitBook,
                "<h1>平铺详情</h1>",
                blankInitSource,
                "$baseUrl/d06/flat",
                "$baseUrl/d06/flat",
                canReName = false
            )
        }
        assertEquals("平铺详情", blankInitBook.name)
    }

    @Test
    fun `D07 detail fills every field and enforces canReName gates`() {
        val body = """
            {
              "name":"新书名",
              "author":"新作者",
              "kind":["科幻","悬疑"],
              "words":"123456",
              "latest":"终章",
              "intro":"<p>第一行<br>第二行</p>",
              "cover":"/cover/d07.jpg",
              "toc":"/toc/d07"
            }
        """.trimIndent()
        val baseSource = BookSource(
            bookSourceUrl = "$baseUrl/source/d07",
            ruleBookInfo = BookInfoRule(
                name = "$.name",
                author = "$.author",
                kind = "$.kind",
                wordCount = "$.words",
                lastChapter = "$.latest",
                intro = "$.intro",
                coverUrl = "$.cover",
                tocUrl = "$.toc",
                canReName = "true"
            )
        )

        fun parse(
            source: BookSource,
            initialName: String,
            initialAuthor: String,
            canReName: Boolean
        ): Book {
            val book = Book(
                bookUrl = "$baseUrl/d07/detail",
                name = initialName,
                author = initialAuthor
            ).apply {
                setUserNameSpace("d07-${UUID.randomUUID()}")
            }
            runBlocking {
                BookInfo.analyzeBookInfo(
                    book,
                    body,
                    source,
                    "$baseUrl/d07/detail",
                    "$baseUrl/d07/redirected/page.html",
                    canReName
                )
            }
            return book
        }

        val protected = parse(baseSource, "保留书名", "保留作者", false)
        assertEquals("保留书名", protected.name)
        assertEquals("保留作者", protected.author)
        assertEquals("科幻,悬疑", protected.kind)
        assertEquals("12.3万字", protected.wordCount)
        assertEquals("终章", protected.latestChapterTitle)
        assertTrue(protected.intro.orEmpty().contains("第一行"))
        assertTrue(protected.intro.orEmpty().contains("第二行"))
        assertFalse(protected.intro.orEmpty().contains("<p>"))
        assertEquals("$baseUrl/cover/d07.jpg", protected.coverUrl)
        assertEquals("$baseUrl/toc/d07", protected.tocUrl)
        assertNull(protected.tocHtml)

        val renamed = parse(baseSource, "旧书名", "旧作者", true)
        assertEquals("新书名", renamed.name)
        assertEquals("新作者", renamed.author)

        val noMarker = baseSource.copy(ruleBookInfo = baseSource.bookInfoRule.copy(canReName = null))
        val markerProtected = parse(noMarker, "固定书名", "固定作者", true)
        assertEquals("固定书名", markerProtected.name)
        assertEquals("固定作者", markerProtected.author)

        val emptyBook = parse(noMarker, "", "", false)
        assertEquals("新书名", emptyBook.name)
        assertEquals("新作者", emptyBook.author)
    }

    @Test
    fun `D08 tocHtml is reused for same-page cache while custom tocUrl is fetched`() {
        val namespace = "d08-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d08",
            ruleBookInfo = BookInfoRule(name = "$.name", author = "$.author"),
            ruleToc = TocRule(
                chapterList = "$.chapters",
                chapterName = "title",
                chapterUrl = "url"
            )
        )
        val cachedBody = """
            {
              "name":"缓存书",
              "author":"缓存作者",
              "chapters":[{"title":"缓存第一章","url":"/c1"}]
            }
        """.trimIndent()
        val cachedBook = Book(
            bookUrl = "$baseUrl/d08/detail-cache",
            tocUrl = "$baseUrl/d08/detail-cache"
        ).apply {
            infoHtml = cachedBody
            setUserNameSpace(namespace)
        }
        val cachedChapters = runBlocking {
            val webBook = WebBook(source, debugLog = false, userNameSpace = namespace)
            webBook.getBookInfo(cachedBook, canReName = false)
            assertEquals(cachedBody, cachedBook.tocHtml)
            webBook.getChapterList(cachedBook)
        }
        assertEquals(listOf("缓存第一章"), cachedChapters.map { it.title })
        assertEquals(listOf("/c1"), cachedChapters.map { it.url })
        assertEquals(0, hits["/d08/detail-cache"]?.get() ?: 0)

        val customSource = source.copy(
            ruleBookInfo = BookInfoRule(
                name = "$.name",
                author = "$.author",
                tocUrl = "$.toc"
            )
        )
        val customBook = Book(bookUrl = "$baseUrl/d08/detail-custom").apply {
            setUserNameSpace("d08-custom-$namespace")
        }
        val customChapters = runBlocking {
            val webBook = WebBook(customSource, debugLog = false, userNameSpace = customBook.getUserNameSpace())
            webBook.getBookInfo(customBook, canReName = false)
            assertEquals("$baseUrl/d08/custom-toc", customBook.tocUrl)
            assertNull(customBook.tocHtml)
            webBook.getChapterList(customBook)
        }
        assertEquals(listOf("自定义第二章"), customChapters.map { it.title })
        assertEquals(1, hits["/d08/detail-custom"]?.get())
        assertEquals(1, hits["/d08/custom-toc"]?.get())
    }

    @Test
    fun `D10 volume vip pay update markers and missing-url fallbacks are preserved`() {
        val namespace = "d10-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d10",
            ruleToc = TocRule(
                chapterList = ".row",
                chapterName = ".name@text",
                chapterUrl = "a@href",
                isVolume = ".volume@text",
                isVip = ".vip@text",
                isPay = ".pay@text",
                updateTime = ".time@text"
            )
        )
        val body = """
            <div class="row">
              <span class="name">卷一</span>
              <span class="volume">true</span>
              <span class="time">2026-12-01</span>
            </div>
            <div class="row">
              <a class="name" href="/c1">VIP章</a>
              <span class="vip">true</span>
              <span class="pay">true</span>
              <span class="time">2026-12-02</span>
            </div>
            <div class="row">
              <span class="name">无链接章</span>
              <span class="time">2026-12-03</span>
            </div>
        """.trimIndent()
        val book = Book(
            bookUrl = "$baseUrl/d10/book",
            tocUrl = "$baseUrl/d10/toc"
        ).apply {
            setUserNameSpace(namespace)
        }

        val chapters = runBlocking {
            BookChapterList.analyzeChapterList(
                book,
                body,
                source,
                "$baseUrl/d10/toc",
                "$baseUrl/d10/toc"
            )
        }

        assertEquals(listOf("卷一", "🔒VIP章", "无链接章"), chapters.map { it.title })
        assertTrue(chapters[0].isVolume)
        assertEquals("卷一0", chapters[0].url)
        assertEquals("2026-12-01", chapters[0].tag)
        assertFalse(chapters[0].isVip)
        assertEquals("/c1", chapters[1].url)
        assertTrue(chapters[1].isVip)
        assertTrue(chapters[1].isPay)
        assertEquals("2026-12-02", chapters[1].tag)
        assertEquals("$baseUrl/d10/toc", chapters[2].url)
        assertEquals("2026-12-03", chapters[2].tag)
        assertEquals(listOf(0, 1, 2), chapters.map { it.index })
    }

    @Test
    fun `D10c toc word count is extracted from update info and removed from tag`() {
        val namespace = "d10c-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d10c",
            ruleToc = TocRule(
                chapterList = ".row",
                chapterName = ".name@text",
                chapterUrl = "a@href",
                updateTime = ".time@text"
            )
        )
        val body = """
            <div class="row">
              <a class="name" href="/c1">第一章</a>
              <span class="time">2026-12-24 字数：12万字</span>
            </div>
            <div class="row">
              <a class="name" href="/c2">第二章</a>
              <span class="time">2026-12-24 1234字</span>
            </div>
            <div class="row">
              <a class="name" href="/c3">第三章</a>
              <span class="time">2026-12-24 更新</span>
            </div>
        """.trimIndent()
        val book = Book(
            bookUrl = "$baseUrl/d10c/book",
            tocUrl = "$baseUrl/d10c/toc"
        ).apply {
            setUserNameSpace(namespace)
        }

        val chapters = runBlocking {
            BookChapterList.analyzeChapterList(
                book,
                body,
                source,
                "$baseUrl/d10c/toc",
                "$baseUrl/d10c/toc"
            )
        }

        assertEquals("12万字", chapters[0].wordCount)
        assertEquals("2026-12-24", chapters[0].tag)
        assertEquals("1234字", chapters[1].wordCount)
        assertEquals("2026-12-24", chapters[1].tag)
        assertNull(chapters[2].wordCount)
        assertEquals("2026-12-24 更新", chapters[2].tag)
    }

    @Test
    fun `D10b reverseToc reverses final directory without changing canonical latest title`() {
        fun analyze(
            rowPrefix: String,
            body: String,
            reverseToc: Boolean,
            latestChapterTitle: String
        ): Pair<List<String>, Book> {
            val source = BookSource(
                bookSourceUrl = "$baseUrl/source/d10b-${UUID.randomUUID()}",
                ruleToc = TocRule(
                    chapterList = "$rowPrefix.row",
                    chapterName = "a@text",
                    chapterUrl = "a@href"
                )
            )
            val book = Book(
                bookUrl = "$baseUrl/d10b/book",
                tocUrl = "$baseUrl/d10b/toc",
                latestChapterTitle = latestChapterTitle,
                readConfig = Book.ReadConfig(reverseToc = reverseToc)
            ).apply {
                setUserNameSpace("d10b-${UUID.randomUUID()}")
            }
            val chapters = runBlocking {
                BookChapterList.analyzeChapterList(
                    book,
                    body,
                    source,
                    "$baseUrl/d10b/toc",
                    "$baseUrl/d10b/toc"
                )
            }
            assertEquals(listOf(0, 1, 2), chapters.map { it.index })
            assertEquals(3, book.totalChapterNum)
            return chapters.map { it.title } to book
        }

        val ascendingBody = """
            <div class="row"><a href="/c1">第一章</a></div>
            <div class="row"><a href="/c2">第二章</a></div>
            <div class="row"><a href="/c3">第三章</a></div>
        """.trimIndent()
        val normal = analyze("", ascendingBody, reverseToc = false, latestChapterTitle = "旧标题")
        val reversed = analyze("", ascendingBody, reverseToc = true, latestChapterTitle = "旧标题")
        assertEquals(listOf("第一章", "第二章", "第三章"), normal.first)
        assertEquals(listOf("第三章", "第二章", "第一章"), reversed.first)
        assertEquals("第三章", normal.second.latestChapterTitle)
        assertEquals("第三章", reversed.second.latestChapterTitle)

        val descendingBody = """
            <div class="row"><a href="/c3">第三章</a></div>
            <div class="row"><a href="/c2">第二章</a></div>
            <div class="row"><a href="/c1">第一章</a></div>
        """.trimIndent()
        val descendingRule = analyze("-", descendingBody, reverseToc = false, latestChapterTitle = "旧标题")
        val descendingRuleReversed = analyze("-", descendingBody, reverseToc = true, latestChapterTitle = "旧标题")
        assertEquals(listOf("第一章", "第二章", "第三章"), descendingRule.first)
        assertEquals(listOf("第三章", "第二章", "第一章"), descendingRuleReversed.first)
        assertEquals("第三章", descendingRule.second.latestChapterTitle)
        assertEquals("第三章", descendingRuleReversed.second.latestChapterTitle)
    }

    @Test
    fun `D12 multiple nextTocUrl pages are fetched concurrently and merged in rule order`() {
        val namespace = "d12-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d12",
            ruleToc = TocRule(
                chapterList = "#list li",
                chapterName = "a@text",
                chapterUrl = "a@href",
                nextTocUrl = "a.next@href"
            )
        )
        val book = Book(
            bookUrl = "$baseUrl/d12/book",
            tocUrl = "$baseUrl/d12/toc-start"
        ).apply {
            setUserNameSpace(namespace)
        }

        val chapters = runBlocking {
            WebBook(source, debugLog = false, userNameSpace = namespace).getChapterList(book)
        }

        assertTrue(d12Ready.await(1, TimeUnit.SECONDS), "两个目录分页请求未同时进入服务端")
        assertTrue(d12MaxActive.get() >= 2, "目录分页并发度=${d12MaxActive.get()}")
        assertEquals("第一章", chapters[0].title)
        assertEquals("并发第二章", chapters[1].title)
        assertEquals("并发第三章", chapters[2].title)
        assertEquals(
            listOf("/d12/c1", "/d12/c2", "/d12/c3"),
            chapters.map { it.url }
        )
        assertEquals(listOf(0, 1, 2), chapters.map { it.index })
        assertEquals(1, hits["/d12/toc-extra-1"]?.get())
        assertEquals(1, hits["/d12/toc-extra-2"]?.get())
    }

    @Test
    fun `D14 empty toc throws TocEmptyException`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d14",
            ruleToc = TocRule(
                chapterList = ".never-exists",
                chapterName = "a@text",
                chapterUrl = "a@href"
            )
        )
        val book = Book(
            bookUrl = "$baseUrl/d14/book",
            tocUrl = "$baseUrl/d14/toc"
        ).apply {
            setUserNameSpace("d14-${UUID.randomUUID()}")
        }

        val error = assertThrows(TocEmptyException::class.java) {
            runBlocking {
                BookChapterList.analyzeChapterList(
                    book,
                    "<div class=\"empty\"></div>",
                    source,
                    "$baseUrl/d14/toc",
                    "$baseUrl/d14/toc"
                )
            }
        }
        assertEquals("目录为空", error.message)
    }

    @Test
    fun `D22 content keeps images absolute against redirect url and caches downloads`() {
        val namespace = "d22-${UUID.randomUUID()}"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d22",
            ruleContent = ContentRule(content = "$.html")
        )
        val book = Book(
            bookUrl = "$baseUrl/d22/book",
            tocUrl = "$baseUrl/d22/book"
        ).apply {
            setRootDir(tempDir.toString())
            setUserNameSpace(namespace)
        }
        val chapter = BookChapter(
            title = "图片章",
            url = "$baseUrl/d22/redirect/sub/page.html",
            baseUrl = "$baseUrl/d22/redirect/sub/page.html"
        )
        val body = """
            {
              "html":"<p>图片前<img src=\"../img/a.png\"><script>alert(1)</script></p><img data-src=\"/d22/second.png\">"
            }
        """.trimIndent()

        val content = runBlocking {
            BookContent.analyzeContent(
                body,
                book,
                chapter,
                source,
                "$baseUrl/d22/base/page.html",
                "$baseUrl/d22/redirect/sub/page.html"
            )
        }

        val firstImage = "$baseUrl/d22/redirect/img/a.png"
        val secondImage = "$baseUrl/d22/second.png"
        assertTrue(content.contains("<img src=\"$firstImage\">"), content)
        assertTrue(content.contains("<img src=\"$secondImage\">"), content)
        assertTrue(content.indexOf(firstImage) < content.indexOf(secondImage), content)
        assertFalse(content.contains("<p>"), content)
        assertFalse(content.contains("<script>"), content)
        assertTrue(content.contains("图片前"), content)

        runBlocking {
            BookHelp.saveImages(this, source, book, chapter, content)
        }
        val cachedFirst = BookHelp.getImage(book, firstImage)
        val cachedSecond = BookHelp.getImage(book, secondImage)
        assertTrue(BookHelp.isImageFile(cachedFirst))
        assertTrue(BookHelp.isImageFile(cachedSecond))
        assertEquals(1, hits["/d22/redirect/img/a.png"]?.get())
        assertEquals(1, hits["/d22/second.png"]?.get())
    }

    @Test
    fun `D23 null response and blank non-volume content fail while volume may stay empty`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/d23",
            ruleContent = ContentRule(content = "$.text")
        )
        fun book(): Book = Book(
            bookUrl = "$baseUrl/d23/book",
            tocUrl = "$baseUrl/d23/toc"
        ).apply {
            setUserNameSpace("d23-${UUID.randomUUID()}")
        }

        val nullError = assertThrows(Exception::class.java) {
            runBlocking {
                BookContent.analyzeContent(
                    null,
                    book(),
                    BookChapter(url = "$baseUrl/d23/c1", title = "空响应"),
                    source,
                    "$baseUrl/d23/c1",
                    "$baseUrl/d23/c1"
                )
            }
        }
        assertEquals("error_get_web_content", nullError.message)

        val blankError = assertThrows(ContentEmptyException::class.java) {
            runBlocking {
                BookContent.analyzeContent(
                    """{"text":""}""",
                    book(),
                    BookChapter(url = "$baseUrl/d23/c2", title = "空正文"),
                    source,
                    "$baseUrl/d23/c2",
                    "$baseUrl/d23/c2"
                )
            }
        }
        assertEquals("内容为空", blankError.message)

        val volumeContent = runBlocking {
            BookContent.analyzeContent(
                """{"text":""}""",
                book(),
                BookChapter(
                    url = "$baseUrl/d23/volume",
                    title = "卷标题",
                    isVolume = true
                ),
                source,
                "$baseUrl/d23/volume",
                "$baseUrl/d23/volume"
            )
        }
        assertEquals("", volumeContent)
    }

    @Test
    fun `D28 toc and content next pages inherit AnalyzeUrl retry from their url options`() {
        val namespace = "d28-${UUID.randomUUID()}"
        val tocSource = BookSource(
            bookSourceUrl = "$baseUrl/source/d28-toc",
            ruleToc = TocRule(
                chapterList = "$.chapters",
                chapterName = "title",
                chapterUrl = "url",
                nextTocUrl = "$.next"
            )
        )
        val tocBook = Book(
            bookUrl = "$baseUrl/d28/book",
            tocUrl = "$baseUrl/d28/toc-start"
        ).apply {
            setUserNameSpace(namespace)
        }

        val chapters = runBlocking {
            WebBook(tocSource, debugLog = false, userNameSpace = namespace)
                .getChapterList(tocBook)
        }
        assertEquals(listOf("目录一", "重试目录二"), chapters.map { it.title })
        assertEquals(2, hits["/d28/toc-retry"]?.get())

        val contentSource = BookSource.fromJson(
            """
            {
              "bookSourceUrl":"$baseUrl/source/d28-content",
              "bookSourceName":"D28 正文",
              "ruleContent":{"content":"$.text","nextContentUrl":"$.next"}
            }
            """.trimIndent()
        ).getOrThrow()
        val contentBook = Book(
            bookUrl = "$baseUrl/d28/book",
            tocUrl = "$baseUrl/d28/chapter-start-redirect"
        ).apply {
            setUserNameSpace("$namespace-content")
        }
        val chapter = BookChapter(
            title = "重试正文",
            url = "$baseUrl/d28/chapter-start-redirect",
            baseUrl = "$baseUrl/d28/chapter-start-redirect"
        )

        val content = runBlocking {
            WebBook(contentSource, debugLog = false, userNameSpace = contentBook.getUserNameSpace())
                .getBookContent(contentBook, chapter, "$baseUrl/d28/next-chapter")
        }
        assertTrue(content.contains("正文第一页"), content)
        assertTrue(content.contains("重试正文第二页"), content)
        assertTrue(content.indexOf("正文第一页") < content.indexOf("重试正文第二页"), content)
        assertEquals(1, "重试正文第二页".toRegex().findAll(content).count(), content)
        assertEquals(2, hits["/d28/chapter-retry"]?.get())
    }

    private fun handleRequest(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        hit(path)
        try {
            when (path) {
                "/d01/search" -> {
                    d01Query.set(exchange.requestURI.rawQuery.orEmpty())
                    respondJson(
                        exchange,
                        """
                        {
                          "items":[
                            {
                              "name":" 皇明 ",
                              "author":" 作者甲 ",
                              "url":"/book/1",
                              "cover":"/cover/1.jpg",
                              "tags":["历史","冒险"],
                              "words":"123456",
                              "latest":"第一百章",
                              "intro":"<p>简介<br>第二行</p>"
                            },
                            {
                              "name":"重复条目",
                              "author":"重复作者",
                              "url":"/book/1",
                              "cover":"/cover/duplicate.jpg"
                            },
                            {
                              "name":"第二本",
                              "author":"作者丙",
                              "url":"$baseUrl/book/2",
                              "cover":"/cover/2.jpg"
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                }

                "/book/explore", "/book/explore-fallback" -> {
                    val fallback = path.endsWith("fallback")
                    if (fallback) {
                        respondJson(
                            exchange,
                            """
                            {"items":[{"name":"搜索规则回退","author":"回退作者","url":"/book/fallback-a"}]}
                            """.trimIndent()
                        )
                    } else {
                        respondJson(
                            exchange,
                            """
                            {
                              "items":[
                                {"name":"探索甲","author":"甲","url":"/book/explore-a","cover":"/cover/explore-a.jpg"},
                                {"name":"探索乙","author":"乙","url":"/book/explore-b","cover":"/cover/explore-b.jpg"}
                              ]
                            }
                            """.trimIndent()
                        )
                    }
                }

                "/d03/search-direct" -> {
                    exchange.responseHeaders.add("Location", "/book/42")
                    exchange.sendResponseHeaders(302, -1)
                    exchange.close()
                }

                "/book/42" -> respondHtml(
                    exchange,
                    """
                    <html><body>
                      <h1>直达书</h1>
                      <span class="author">作者乙</span>
                      <p class="intro">直达简介</p>
                      <a class="toc" href="/book/42">目录</a>
                    </body></html>
                    """.trimIndent()
                )

                "/d04/detail" -> respondHtml(
                    exchange,
                    """
                    <html><body>
                      <h1>空列表详情</h1>
                      <span class="author">页内作者</span>
                      <span class="latest">最终章</span>
                    </body></html>
                    """.trimIndent()
                )

                "/d08/detail-cache" -> respondJson(
                    exchange,
                    """{"name":"不应请求","author":"不应请求","chapters":[]}"""
                )

                "/d08/detail-custom" -> respondJson(
                    exchange,
                    """{"name":"自定义书","author":"自定义作者","toc":"/d08/custom-toc"}"""
                )

                "/d08/custom-toc" -> respondJson(
                    exchange,
                    """{"chapters":[{"title":"自定义第二章","url":"/c2"}]}"""
                )

                "/d12/toc-start" -> respondHtml(
                    exchange,
                    """
                    <html><body>
                      <ul id="list"><li><a href="/d12/c1">第一章</a></li></ul>
                      <a class="next" href="/d12/toc-extra-1">下一页二</a>
                      <a class="next" href="/d12/toc-extra-1">重复下一页二</a>
                      <a class="next" href="/d12/toc-extra-2">下一页三</a>
                    </body></html>
                    """.trimIndent()
                )

                "/d12/toc-extra-1", "/d12/toc-extra-2" -> {
                    val active = d12Active.incrementAndGet()
                    d12MaxActive.accumulateAndGet(active, ::maxOf)
                    d12Ready.countDown()
                    try {
                        d12Ready.await(3, TimeUnit.SECONDS)
                        Thread.sleep(60)
                    } finally {
                        d12Active.decrementAndGet()
                    }
                    val second = path.endsWith("1")
                    val title = if (second) "并发第二章" else "并发第三章"
                    val chapterUrl = if (second) "/d12/c2" else "/d12/c3"
                    respondHtml(
                        exchange,
                        "<ul id=\"list\"><li><a href=\"$chapterUrl\">$title</a></li></ul>"
                    )
                }

                "/d22/redirect/img/a.png", "/d22/second.png" -> respondPng(exchange)

                "/d28/toc-start" -> respondJson(
                    exchange,
                    """
                    {
                      "chapters":[{"title":"目录一","url":"/d28/c1"}],
                      "next":"/d28/toc-retry,{\"retry\":1}"
                    }
                    """.trimIndent()
                )

                "/d28/toc-retry" -> {
                    if (hits[path]?.get() == 1) {
                        respondJson(exchange, """{"chapters":[]}""", status = 500)
                    } else {
                        respondJson(
                            exchange,
                            """{"chapters":[{"title":"重试目录二","url":"/d28/c2"}],"next":""}"""
                        )
                    }
                }

                "/d28/chapter-start" -> respondJson(
                    exchange,
                    """
                    {
                      "text":"正文第一页",
                      "next":"/d28/chapter-retry,{\"retry\":1}"
                    }
                    """.trimIndent()
                )

                "/d28/chapter-start-redirect" -> {
                    exchange.responseHeaders.add("Location", "$baseUrl/d28/chapter-start")
                    exchange.sendResponseHeaders(302, -1)
                    exchange.close()
                }

                "/d28/chapter-retry" -> {
                    if (hits[path]?.get() == 1) {
                        respondJson(exchange, """{"text":"不应成功"}""", status = 500)
                    } else {
                        respondJson(exchange, """{"text":"重试正文第二页","next":""}""")
                    }
                }

                else -> respondJson(exchange, """{"error":"not found","path":"$path"}""", status = 404)
            }
        } catch (e: Throwable) {
            runCatching {
                respondJson(exchange, """{"error":"fixture failure"}""", status = 500)
            }
        }
    }

    private fun hit(path: String) {
        hits.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
    }

    private fun respondJson(exchange: HttpExchange, json: String, status: Int = 200) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun respondHtml(exchange: HttpExchange, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun respondPng(exchange: HttpExchange) {
        val bytes = Base64.getDecoder().decode(ONE_PIXEL_PNG)
        exchange.responseHeaders.add("Content-Type", "image/png")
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

    companion object {
        private const val ONE_PIXEL_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    }
}
