package io.legado.app.help

import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.data.entities.BaseSource
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.model.analyzeRule.QueryTTF
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.Base64
import java.util.UUID

class JsExtensionsFontTest {

    @field:TempDir
    lateinit var tempDir: Path

    private var originalAdapter: ReaderAdapterInterface? = null
    private val namespace = "font-${UUID.randomUUID()}"

    private val extensions = object : JsExtensions {
        override val source: BaseSource? = null
        override val userNameSpace: String = namespace
        override val logger: DebugLog? = null
    }

    private val fontBase64: String by lazy {
        val stream = javaClass.getResourceAsStream("/web/static/fonts/instrument-sans.ttf")
            ?: error("missing instrument-sans.ttf test resource")
        Base64.getEncoder().encodeToString(stream.use { it.readBytes() })
    }

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
    }

    @AfterEach
    fun tearDown() {
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    private fun eval(
        script: String,
        extraBindings: Map<String, Any?> = emptyMap()
    ): Any? = SafeScriptEngine.eval(
        script,
        mapOf("java" to extensions) + extraBindings
    )

    @Test
    fun `queryTTF base64 forms return usable fonts`() {
        val bindings = mapOf("payload" to fontBase64)
        val first = eval("java.queryTTF(payload)", bindings) as QueryTTF
        val second = eval("java.queryTTF(payload)", bindings) as QueryTTF
        val direct = eval("java.queryBase64TTF(payload)", bindings) as QueryTTF

        assertNotNull(first)
        assertNotNull(second)
        assertNotNull(direct)
        assertEquals(first.getGlyfIdByUnicode(65), second.getGlyfIdByUnicode(65))
        assertEquals(first.getGlyfIdByUnicode(65), direct.getGlyfIdByUnicode(65))
        assertEquals(true, eval("java.queryTTF(payload).getGlyfIdByUnicode(65) > 0", bindings))
        assertNull(eval("java.queryTTF(null)"))
        assertNull(eval("java.queryBase64TTF(null)"))
        assertEquals(
            "caught",
            eval("try { java.queryTTF('bm90LWEtdHRm'); 'returned' } catch (e) { 'caught' }")
        )
    }

    @Test
    fun `replaceFont preserves glyph mapping whitespace and astral code points`() {
        val font = extensions.queryBase64TTF(fontBase64)!!
        val fontBinding = mapOf("font" to font)

        assertEquals(
            "Reader 123",
            eval("java.replaceFont(text, font, font, false)", fontBinding + ("text" to "Reader 123"))
        )
        assertEquals(
            "Reader 123",
            eval("java.replaceFont(text, font, font)", fontBinding + ("text" to "Reader 123"))
        )
        assertEquals(
            " \t",
            eval("java.replaceFont(text, font, font, true)", fontBinding + ("text" to " \t"))
        )
        assertEquals(
            "A\uE000 B",
            eval("java.replaceFont(text, font, font, false)", fontBinding + ("text" to "A\uE000 B"))
        )
        assertEquals(
            "A B",
            eval("java.replaceFont(text, font, font, true)", fontBinding + ("text" to "A\uE000 B"))
        )
        assertEquals(
            "A😀B",
            eval("java.replaceFont(text, font, font, false)", fontBinding + ("text" to "A😀B"))
        )
        assertEquals(
            "AB",
            eval("java.replaceFont(text, font, font, true)", fontBinding + ("text" to "A😀B"))
        )
        assertEquals(
            "A\uE000",
            eval("java.replaceFont(text, null, null, true)", mapOf("text" to "A\uE000"))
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
