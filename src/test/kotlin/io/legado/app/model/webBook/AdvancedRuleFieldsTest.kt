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
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.help.BookHelp
import io.legado.app.help.ImageDecoder
import io.legado.app.help.SourceAnalyzer
import io.legado.app.help.http.StrResponse
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.DebugLog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class AdvancedRuleFieldsTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val requests = Collections.synchronizedList(ArrayList<String>())
    private val oldTocRequests = AtomicInteger()

    @BeforeEach
    fun startServer() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/detail") { exchange ->
            requests += "detail"
            respondJson(
                exchange,
                """{"name":"Refreshed","toc":"$baseUrl/new-toc"}"""
            )
        }
        server.createContext("/old-toc") { exchange ->
            oldTocRequests.incrementAndGet()
            respondJson(exchange, """{"chapters":[]}""")
        }
        server.createContext("/new-toc") { exchange ->
            requests += "new-toc"
            respondJson(
                exchange,
                """{"chapters":[{"title":"First","url":"$baseUrl/c1"}]}"""
            )
        }
        server.createContext("/extra") { exchange ->
            respondText(exchange, "Sub text fetched over HTTP")
        }
        server.createContext("/encoded-image") { exchange ->
            val bytes = byteArrayOf(0, 1, 2, 3)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
        ReaderAdapterHelper.setAdapter(originalAdapter!!)
    }

    @Test
    fun `preUpdateJs refreshes toc url inside engine and is gated outside it`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/pre-update",
            ruleBookInfo = BookInfoRule(
                name = "$.name",
                tocUrl = "$.toc",
                canReName = "true"
            ),
            ruleToc = TocRule(
                preUpdateJs = "java.refreshTocUrl()",
                chapterList = "$.chapters",
                chapterName = "title",
                chapterUrl = "url"
            )
        )
        val namespace = "pre-update-${UUID.randomUUID()}"
        val book = testBook(
            bookUrl = "$baseUrl/detail",
            tocUrl = "$baseUrl/old-toc",
            namespace = namespace
        )

        val chapters = runBlocking {
            WebBook(
                bookSource = source,
                debugLog = false,
                userNameSpace = namespace
            ).getChapterList(book, runPreUpdateJs = true)
        }

        assertEquals(listOf("First"), chapters.map { it.title })
        assertEquals("$baseUrl/new-toc", book.tocUrl)
        assertEquals("Refreshed", book.name)
        assertEquals(listOf("detail", "new-toc"), requests)
        assertEquals(0, oldTocRequests.get())

        assertThrows(IllegalStateException::class.java) {
            AnalyzeRule(book, source).refreshTocUrl()
        }
        assertThrows(IllegalStateException::class.java) {
            AnalyzeRule(book, source).reGetBook()
        }
    }

    @Test
    fun `formatJs runs in final order with persistent gInt and preserves vip pay flags`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/format",
            ruleToc = TocRule(
                chapterList = "$.chapters",
                chapterName = "title",
                chapterUrl = "url",
                isVip = "vip",
                isPay = "pay",
                formatJs = "gInt = gInt + 1; " +
                    "(index < 10 ? '0' : '') + index + ' ' + title + ' #' + gInt"
            )
        )
        val book = testBook(
            bookUrl = "$baseUrl/book",
            tocUrl = "$baseUrl/toc",
            namespace = "format-${UUID.randomUUID()}"
        )
        val body = """
            {
              "chapters": [
                {"title":"Alpha","url":"$baseUrl/a","vip":false,"pay":false},
                {"title":"Beta","url":"$baseUrl/b","vip":true,"pay":true}
              ]
            }
        """.trimIndent()

        val chapters = runBlocking {
            BookChapterList.analyzeChapterList(
                book,
                body,
                source,
                "$baseUrl/toc",
                "$baseUrl/toc"
            )
        }

        assertEquals(
            listOf("01 Alpha #1", "02 🔒Beta #2"),
            chapters.map { it.title }
        )
        assertFalse(chapters[0].isVip)
        assertFalse(chapters[0].isPay)
        assertTrue(chapters[1].isVip)
        assertTrue(chapters[1].isPay)
        assertEquals(listOf(0, 1), chapters.map { it.index })
    }

    @Test
    fun `subContent fetches url and title override extracts title image`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/content",
            ruleContent = ContentRule(
                content = "$.text",
                subContent = "$.extra",
                title = "$.heading"
            )
        )
        val book = testBook(
            bookUrl = "$baseUrl/book",
            tocUrl = "$baseUrl/toc",
            namespace = "content-${UUID.randomUUID()}"
        )
        val chapter = BookChapter(
            index = 0,
            title = "Old title",
            url = "$baseUrl/chapter",
            baseUrl = "$baseUrl"
        )
        val body = """
            {
              "text":"<p>Main body</p>",
              "extra":"$baseUrl/extra",
              "heading":"Better title https://img.test/cover.png"
            }
        """.trimIndent()

        val content = runBlocking {
            BookContent.analyzeContent(
                body,
                book,
                chapter,
                source,
                "$baseUrl/chapter",
                "$baseUrl/chapter"
            )
        }

        assertTrue(content.contains("Main body"))
        assertTrue(content.contains("Sub text fetched over HTTP"))
        assertEquals("Better title", chapter.title)
        assertEquals("https://img.test/cover.png", chapter.imgUrl)
    }

    @Test
    fun `audio subContent is stored as lyric instead of appended to text`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/audio",
            ruleContent = ContentRule(
                content = "$.text",
                subContent = "$.extra"
            )
        )
        val book = testBook(
            bookUrl = "$baseUrl/audio-book",
            tocUrl = "$baseUrl/toc",
            namespace = "audio-${UUID.randomUUID()}"
        ).apply { type = 1 }
        val chapter = BookChapter(
            index = 0,
            title = "Audio",
            url = "$baseUrl/chapter",
            baseUrl = "$baseUrl"
        )
        val body = """{"text":"Audio body","extra":"$baseUrl/extra"}"""

        val content = runBlocking {
            BookContent.analyzeContent(
                body,
                book,
                chapter,
                source,
                "$baseUrl/chapter",
                "$baseUrl/chapter"
            )
        }

        assertEquals("Audio body", content)
        assertFalse(content.contains("Sub text"))
        assertNotNull(chapter.variable)
        assertTrue(chapter.variable!!.contains("lyric"))
        assertTrue(chapter.variable!!.contains("Sub text fetched over HTTP"))
    }

    @Test
    fun `imageDecode decrypts content images while plain unchanged bytes pass through`() {
        val decodedImage = java.util.Base64.getDecoder().decode(ONE_PIXEL_PNG)
        val decodeRule =
            "Packages.java.util.Base64.getDecoder().decode('$ONE_PIXEL_PNG')"
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/image",
            coverDecodeJs = decodeRule,
            ruleContent = ContentRule(imageDecode = decodeRule)
        )
        val book = testBook(
            bookUrl = "$baseUrl/image-book",
            tocUrl = "$baseUrl/toc",
            namespace = "image-${UUID.randomUUID()}"
        )
        val src = "$baseUrl/encoded-image"

        assertArrayEquals(
            decodedImage,
            ImageDecoder.decodeContent(src, byteArrayOf(9, 8, 7), source, book)
        )
        assertArrayEquals(
            decodedImage,
            ImageDecoder.decodeCover(src, byteArrayOf(9, 8, 7), source, book)
        )
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            ImageDecoder.decodeContent(src, byteArrayOf(1, 2, 3), BookSource(), book)
        )

        runBlocking {
            BookHelp.saveImage(source, book, src)
        }
        val cached = BookHelp.getImage(book, src)
        assertTrue(BookHelp.isImageFile(cached))
        assertArrayEquals(decodedImage, cached.readBytes())
    }

    @Test
    fun `modern source analyzer preserves every advanced rule field`() {
        val source = SourceAnalyzer.jsonToBookSource(
            """
            {
              "bookSourceUrl":"https://source.example",
              "bookSourceName":"Fields",
              "coverDecodeJs":"coverRule",
              "jsLib":"function helper() { return 1; }",
              "eventListener":true,
              "customButton":true,
              "variableComment":"变量说明",
              "exploreScreen":"筛选说明",
              "loginUi":[{"name":"account","type":"text"}],
              "ruleReview":{
                "reviewUrl":"/review",
                "contentRule":".review@text"
              },
              "ruleToc":{
                "preUpdateJs":"preRule",
                "formatJs":"formatRule",
                "isPay":"payFlag"
              },
              "ruleContent":{
                "subContent":"subRule",
                "title":"titleRule",
                "imageDecode":"imageRule",
                "payAction":"payActionRule",
                "callBackJs":"callbackRule"
              }
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals("coverRule", source.coverDecodeJs)
        assertEquals("function helper() { return 1; }", source.jsLib)
        assertTrue(source.eventListener)
        assertTrue(source.customButton)
        assertEquals("变量说明", source.variableComment)
        assertEquals("筛选说明", source.exploreScreen)
        assertTrue(source.loginUi.orEmpty().contains("\"account\""), source.loginUi)
        assertEquals("/review", source.ruleReview?.reviewUrl)
        assertEquals(".review@text", source.ruleReview?.contentRule)
        assertEquals("preRule", source.ruleToc?.preUpdateJs)
        assertEquals("formatRule", source.ruleToc?.formatJs)
        assertEquals("payFlag", source.ruleToc?.isPay)
        assertEquals("subRule", source.ruleContent?.subContent)
        assertEquals("titleRule", source.ruleContent?.title)
        assertEquals("imageRule", source.ruleContent?.imageDecode)
        assertEquals("payActionRule", source.ruleContent?.payAction)
        assertEquals("callbackRule", source.ruleContent?.callBackJs)
    }

    @Test
    fun `file book info resolves and deduplicates download URLs`() {
        val source = BookSource(
            bookSourceUrl = "$baseUrl/source/file",
            ruleBookInfo = BookInfoRule(
                name = "$.name",
                canReName = "true",
                downloadUrls = "$.files"
            )
        )
        val book = testBook(
            bookUrl = "$baseUrl/file-detail",
            tocUrl = "$baseUrl/file-detail",
            namespace = "file-${UUID.randomUUID()}"
        ).apply {
            type = BookType.file
        }

        runBlocking {
            BookInfo.analyzeBookInfo(
                book,
                """{"name":"Download","files":["/a.epub","/b.txt","/a.epub"]}""",
                source,
                "$baseUrl/file-detail",
                "$baseUrl/file-detail",
                true
            )
        }

        assertEquals("Download", book.name)
        assertEquals(
            listOf("$baseUrl/a.epub", "$baseUrl/b.txt"),
            book.downloadUrls
        )
    }

    private fun testBook(
        bookUrl: String,
        tocUrl: String,
        namespace: String
    ): Book = Book(
        bookUrl = bookUrl,
        tocUrl = tocUrl,
        origin = "$baseUrl/source",
        name = "Original",
        author = "Tester"
    ).apply {
        setRootDir(tempDir.toString())
        setUserNameSpace(namespace)
    }

    private fun respondJson(exchange: HttpExchange, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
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

    companion object {
        private const val ONE_PIXEL_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    }
}
