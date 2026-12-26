package io.legado.app.model.analyzeRule

import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class AnalyzeUrlBindingsTest {

    @field:TempDir
    lateinit var tempDir: Path

    private var originalAdapter: ReaderAdapterInterface? = null

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
    }

    @AfterEach
    fun tearDown() {
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `url js exposes page keyword speech book source baseUrl and result`() {
        val book = Book(
            bookUrl = "https://example.test/book",
            originName = "book",
            name = "皇明",
            author = "雨落未敢愁"
        ).apply {
            setUserNameSpace("alice")
        }
        val source = BookSource(
            bookSourceUrl = "https://example.test/source",
            bookSourceName = "URL 绑定源",
            bookSourceGroup = "test"
        )
        val analyzeUrl = AnalyzeUrl(
            mUrl = "https://example.test/api",
            key = "皇明",
            page = 3,
            speakText = "语音正文",
            speakSpeed = 7,
            baseUrl = "https://example.test/base/",
            source = source,
            ruleData = book
        )

        assertEquals(
            "3|皇明|语音正文|7|https://example.test|皇明|URL 绑定源|payload|alice",
            analyzeUrl.evalJS(
                "page + '|' + key + '|' + speakText + '|' + speakSpeed + '|' + baseUrl + '|' + " +
                    "book.name + '|' + source.bookSourceName + '|' + result + '|' + " +
                    "java.getUserNameSpace()",
                "payload"
            )
        )
    }

    @Test
    fun `url js preserves explicit null page key and speech bindings`() {
        val analyzeUrl = AnalyzeUrl(
            mUrl = "https://example.test/api",
            baseUrl = "https://example.test/base/",
            ruleData = Book(bookUrl = "https://example.test/book", name = "Null Bindings", author = "A")
        )

        assertEquals(
            "true|true|true|true|true",
            analyzeUrl.evalJS(
                "(page === null) + '|' + (key === null) + '|' + (speakText === null) + '|' + " +
                    "(speakSpeed === null) + '|' + (result === null)"
            )
        )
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
