package io.legado.app.help

import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import io.legado.app.help.http.StrResponse

class SafeScriptEngineCompatTest {

    @Test
    fun `jsoup element bindings can still evaluate baseUrl`() {
        val menu = Jsoup.parse("<div class='menu'><span>ok</span></div>").select("div.menu")
        val result = SafeScriptEngine.eval(
            "baseUrl",
            mapOf(
                "baseUrl" to "https://m.biquge365.net/shu/344442/",
                "result" to menu
            )
        )
        assertEquals("https://m.biquge365.net/shu/344442/", result)
    }

    @Test
    fun `global org root and importClass expose jsoup`() {
        assertEquals(
            "ok",
            SafeScriptEngine.eval("org.jsoup.Jsoup.parse('<p>ok</p>').select('p').text()", emptyMap())
        )
        assertEquals(
            "ok2",
            SafeScriptEngine.eval(
                "importClass(org.jsoup.Jsoup); Jsoup.parse('<p>ok2</p>').select('p').text()",
                emptyMap()
            )
        )
    }

    @Test
    fun `JavaImporter resolves allowed packages inside with`() {
        val script = """
            var imp = new JavaImporter();
            imp.importPackage(Packages.java.util, Packages.java.lang);
            with (imp) {
                var s = new String('abc');
                Base64.getUrlEncoder().encodeToString(s.getBytes('UTF-8'))
            }
        """.trimIndent()
        assertEquals("YWJj", SafeScriptEngine.eval(script, emptyMap()))
    }

    @Test
    fun `JavaImporter and Packages still reject dangerous classes`() {
        assertNull(SafeScriptEngine.eval("Packages.java.lang.Runtime.getRuntime()", emptyMap()))
        assertNull(SafeScriptEngine.eval("Packages.java.io.File.createTempFile('x', 'y')", emptyMap()))
        assertNull(SafeScriptEngine.eval("Packages.java.lang.Class.forName('java.lang.Runtime')", emptyMap()))
        assertEquals(
            "undefined",
            SafeScriptEngine.eval(
                "var imp = new JavaImporter(); imp.importPackage(Packages.java.lang); with (imp) { typeof Runtime }",
                emptyMap()
            )
        )
        assertEquals("undefined", SafeScriptEngine.eval("typeof getClass", emptyMap()))
    }

    @Test
    fun `java API objects are returned to host code without a Rhino wrapper`() {
        val response = StrResponse("https://example.test/chapter", "ok")

        assertSame(
            response,
            SafeScriptEngine.eval("java", mapOf("java" to response))
        )
    }
}
