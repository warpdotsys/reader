package io.legado.app.help

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 引擎矩阵 E04/F06：同图并发去重、失败不落盘、正文/图片磁盘缓存生命周期。
 */
class BookHelpCacheMatrixTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var baseUrl: String
    private var originalAdapter: ReaderAdapterInterface? = null
    private val sameHits = AtomicInteger()
    private val retryHits = AtomicInteger()
    private val pngBytes = Base64.getDecoder().decode(ONE_PIXEL_PNG)

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        executor = Executors.newCachedThreadPool()
        server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.executor = executor
        server.createContext("/same") { exchange ->
            sameHits.incrementAndGet()
            Thread.sleep(220)
            respondPng(exchange)
        }
        server.createContext("/retry") { exchange ->
            if (retryHits.incrementAndGet() == 1) {
                respondText(exchange, "not an image")
            } else {
                respondPng(exchange)
            }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterEach
    fun tearDown() {
        server.stop(0)
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `E04 concurrent image saves share one download and invalid bytes remain retryable`() {
        val source = BookSource(bookSourceUrl = "$baseUrl/source/image")
        val book = testBook("concurrent")

        repeat(5) { round ->
            val expectedHits = round + 1
            val sharedSrc = "$baseUrl/same/cover-$round.bin?version=$round"
            runBlocking {
                coroutineScope {
                    (1..8).map {
                        async(Dispatchers.Default) {
                            BookHelp.saveImage(source, book, sharedSrc)
                        }
                    }.awaitAll()
                }
            }

            assertEquals(expectedHits, sameHits.get(), "round=$round")
            val sharedFile = BookHelp.getImage(book, sharedSrc)
            assertTrue(BookHelp.isImageFile(sharedFile))
            assertArrayEquals(pngBytes, sharedFile.readBytes())
        }

        val retrySrc = "$baseUrl/retry/picture.bin?version=2"
        runBlocking { BookHelp.saveImage(source, book, retrySrc) }
        assertEquals(1, retryHits.get())
        assertFalse(BookHelp.isImageFile(BookHelp.getImage(book, retrySrc)))

        runBlocking { BookHelp.saveImage(source, book, retrySrc) }
        assertEquals(2, retryHits.get())
        assertTrue(BookHelp.isImageFile(BookHelp.getImage(book, retrySrc)))
    }

    @Test
    fun `F06 chapter text and image cache round trip overwrite delete and selective clear`() {
        val source = BookSource(bookSourceUrl = "$baseUrl/source/content")
        val book = testBook("content")
        val chapter = BookChapter(
            index = 3,
            title = "缓存章",
            url = "$baseUrl/chapter/3",
            baseUrl = "$baseUrl/chapter/3"
        )
        val imageUrl = "$baseUrl/same/chapter-image"
        val content = """<p>正文缓存</p><img src="$imageUrl">"""

        runBlocking {
            BookHelp.saveContent(this, source, book, chapter, content)
        }

        assertEquals(content, BookHelp.getContent(book, chapter))
        val cacheDir = BookHelp.getBookCacheDir(book)
        assertTrue(java.io.File(cacheDir, "3.txt").isFile)
        assertEquals(1, sameHits.get())
        val imageFile = BookHelp.getImage(book, imageUrl)
        assertTrue(BookHelp.isImageFile(imageFile))
        assertArrayEquals(pngBytes, imageFile.readBytes())

        BookHelp.saveText(book, chapter, "覆盖后的正文")
        assertEquals("覆盖后的正文", BookHelp.getContent(book, chapter))
        BookHelp.delContent(book, chapter)
        assertNull(BookHelp.getContent(book, chapter))

        BookHelp.saveText(book, chapter, "再次写入")
        BookHelp.clearContentCache(book)
        assertNull(BookHelp.getContent(book, chapter))
        assertTrue(imageFile.isFile, "清正文缓存不能误删同书图片缓存")

        val dataUri = "data:image/png;base64,$ONE_PIXEL_PNG"
        runBlocking { BookHelp.saveImage(source, book, dataUri) }
        assertTrue(BookHelp.isImageFile(BookHelp.getImage(book, dataUri)))
    }

    private fun testBook(prefix: String): Book = Book(
        bookUrl = "https://cache.example/$prefix/${UUID.randomUUID()}",
        origin = "https://cache.example/source/$prefix",
        name = "缓存测试",
        author = "测试作者"
    ).apply {
        setRootDir(tempDir.toString())
        setUserNameSpace("cache-$prefix-${UUID.randomUUID()}")
    }

    private fun respondPng(exchange: HttpExchange) {
        exchange.responseHeaders.add("Content-Type", "image/png")
        exchange.sendResponseHeaders(200, pngBytes.size.toLong())
        exchange.responseBody.use { it.write(pngBytes) }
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
