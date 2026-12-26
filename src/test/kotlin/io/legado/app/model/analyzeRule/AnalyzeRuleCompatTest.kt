package io.legado.app.model.analyzeRule

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.SafeScriptEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mozilla.javascript.NativeObject

class AnalyzeRuleCompatTest {

    @Test
    fun `regex element keeps empty optional capture groups instead of throwing`() {
        val rule = AnalyzeRule(Book(), BookSource()).setContent("b")

        assertEquals(listOf("b", "", "b"), rule.getElement(":(a)?(b)"))
    }

    @Test
    fun `native object rule resolves template before field lookup and replacement`() {
        val nativeObject = SafeScriptEngine.eval("({name:'Bob'})", emptyMap())
        assertTrue(nativeObject is NativeObject)

        val rule = AnalyzeRule(Book(), BookSource())

        assertEquals("Bob", rule.getString("{{'name'}}", nativeObject))
        assertEquals("B0b", rule.getString("name##o##0", nativeObject))
    }
}
