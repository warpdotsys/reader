package io.legado.app.model.analyzeRule

import com.google.gson.internal.LinkedTreeMap
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

class AnalyzeRuleAdvancedTest {

    @field:TempDir
    lateinit var tempDir: Path

    private var originalAdapter: ReaderAdapterInterface? = null

    @AfterEach
    fun restoreAdapter() {
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `LinkedTreeMap supports direct field access for string and list results`() {
        val map = LinkedTreeMap<String, Any>()
        map["title"] = "linked-title"
        map["tags"] = listOf("one", "two")
        val rule = AnalyzeRule(Book(), BookSource()).setContent(map)

        assertEquals("linked-title", rule.getString("title"))
        assertEquals(listOf("one", "two"), rule.getStringList("tags"))
    }

    @Test
    fun `getString unescape overload preserves literal entities when disabled`() {
        val rule = AnalyzeRule(Book(), BookSource())
            .setContent("""{"text":"A&nbsp;B &amp; C"}""")

        assertEquals("A&nbsp;B &amp; C", rule.getString("$.text", false))
        assertEquals("A\u00a0B & C", rule.getString("$.text", true))
    }

    @Test
    fun `static source rule and replacement regex caches are bounded`() {
        val rule = AnalyzeRule(Book(), BookSource()).setContent("<div id='sample'>x</div>")

        assertEquals("x", rule.getString("div#sample@text"))
        assertEquals("x", rule.getString("div#sample@text"))
        assertEquals("y", rule.getString("div#sample@text##x##y"))
        assertEquals("y", rule.getString("div#sample@text##x##y"))

        val ruleCacheField = AnalyzeRule::class.java.getDeclaredField("stringRuleCache")
        ruleCacheField.isAccessible = true
        val ruleCache = ruleCacheField.get(rule) as Map<*, *>
        assertEquals(1, ruleCache.size)

        val regexCacheField = AnalyzeRule::class.java.getDeclaredField("regexCache")
        regexCacheField.isAccessible = true
        val regexCache = regexCacheField.get(rule) as Map<*, *>
        assertEquals(1, regexCache.size)

        repeat(270) { index ->
            rule.getString("span.item$index@text")
        }
        assertTrue(ruleCache.size <= 256, "rule cache grew to ${ruleCache.size}")
        assertTrue(regexCache.size <= 256, "regex cache grew to ${regexCache.size}")
    }

    @Test
    fun `webJs rule forwards DOM result html baseUrl and cache flags`() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        val captured = AtomicReference<RemoteWebviewRequest?>()
        ReaderAdapterHelper.setAdapter(WebJsAdapter(tempDir, captured))
        val source = BookSource(
            bookSourceUrl = "https://source.test/book",
            header = """{"X-WebJs":"present"}"""
        ).apply { setUserNameSpace("webjs-user") }
        val book = Book().apply { setUserNameSpace("webjs-user") }
        val rule = AnalyzeRule(book, source)
            .setBaseUrl("https://base.test/page")
            .setContent("<div id='dom'>webjs-dom</div>")

        assertEquals(listOf("one", "two"), rule.getStringList("@webjs:return result"))
        val first = captured.get()
        assertNotNull(first)
        assertTrue(first!!.isRule)
        assertTrue(first.cacheFirst)
        assertEquals("https://base.test/page", first.url)
        assertEquals("https://source.test/book", first.tag)
        assertEquals("webjs-user", first.userNameSpace)
        assertEquals("present", first.headerMap?.get("X-WebJs"))
        assertTrue(first.html.orEmpty().contains("webjs-dom"))
        assertTrue(first.ruleResult.orEmpty().contains("webjs-dom"))
        assertTrue(first.javaScript.orEmpty().startsWith("return result"))

        assertEquals("webjs-string", rule.getString("@webjs:return result.name"))
        assertTrue(captured.get()!!.isRule)
    }

    private class WebJsAdapter(
        private val root: Path,
        private val captured: AtomicReference<RemoteWebviewRequest?>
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
        ): StrResponse? = getStrResponseByRemoteWebview(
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

        override suspend fun getStrResponseByRemoteWebview(
            request: RemoteWebviewRequest
        ): StrResponse? {
            captured.set(request)
            val body = when {
                request.javaScript.orEmpty().contains("result") &&
                    request.javaScript.orEmpty().contains("name") -> "webjs-string"
                else -> "[\"one\",\"two\"]"
            }
            return StrResponse(request.url ?: "https://source.test/book", body)
        }
    }
}
