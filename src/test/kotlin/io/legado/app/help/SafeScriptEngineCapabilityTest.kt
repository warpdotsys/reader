package io.legado.app.help

import io.legado.app.data.entities.Book
import io.legado.app.help.http.StrResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.nio.file.Files
import javax.crypto.Cipher

class SafeScriptEngineCapabilityTest {

    class FileSink {
        fun read(file: java.io.File): String = file.readText()
    }

    @Test
    fun `bound java objects cannot expose reflected classes`() {
        val element = Jsoup.parse("<p>safe</p>").selectFirst("p")!!
        val bindings = mapOf(
            "java" to StrResponse("https://example.test", "ok"),
            "list" to ArrayList(listOf("a", "b")),
            "element" to element
        )
        val attempts = listOf(
            "java.getClass()",
            "list.getClass()",
            "element.getClass()",
            "java.getClass().forName('java.lang.Runtime')",
            "org.jsoup.Jsoup.parse('<p>x</p>').getClass()",
            "org.jsoup.Jsoup.getClass()",
            "org.jsoup.Jsoup.class.forName('java.lang.Runtime')"
        )

        attempts.forEach { script ->
            val result = SafeScriptEngine.evalDetailed(script, bindings)
            assertFalse(result.isSuccess, "$script unexpectedly succeeded: ${result.value}")
        }
        assertNull(SafeScriptEngine.eval("java.class", bindings))
        assertNull(SafeScriptEngine.eval("list.class", bindings))
        assertNull(SafeScriptEngine.eval("element.class", bindings))
        assertEquals("undefined", SafeScriptEngine.eval("typeof java.class", bindings))
        assertEquals("undefined", SafeScriptEngine.eval("typeof element.getClass", bindings))
        assertEquals("undefined", SafeScriptEngine.eval("typeof org.jsoup.Jsoup.class", emptyMap()))
        assertEquals(false, SafeScriptEngine.eval(
            "var exposed = false; for (var key in java) if (key === 'getClass') exposed = true; exposed",
            bindings
        ))
        assertFalse(
            SafeScriptEngine.evalDetailed(
                "var bytes = new java.lang.String('x').getBytes('UTF-8'); bytes.getClass()",
                emptyMap()
            ).isSuccess
        )
        assertEquals(
            "undefined",
            SafeScriptEngine.eval(
                "typeof okhttp3['ResponseBody\$Companion\$asResponseBody\$1']",
                emptyMap()
            )
        )
    }

    @Test
    fun `dangerous return values stay opaque instead of becoming file capabilities`() {
        val tempFile = Files.createTempFile("reader-opaque-", ".txt").toFile()
        try {
            tempFile.writeText("must not become a script capability")
            val book = Book(
                bookUrl = "https://example.test/book",
                originName = tempFile.name,
                name = "Opaque",
                author = "Writer",
                isInShelf = true
            ).apply {
                setRootDir(tempFile.parent)
            }
            val bindings = mapOf("book" to book, "sink" to FileSink())

            assertEquals(
                "object",
                SafeScriptEngine.eval("typeof book.getLocalFile()", bindings)
            )
            assertEquals(
                "undefined",
                SafeScriptEngine.eval("typeof book.getLocalFile().delete", bindings)
            )
            assertEquals(
                "undefined",
                SafeScriptEngine.eval("typeof book.getLocalFile().getClass", bindings)
            )
            assertEquals(
                "[opaque]",
                SafeScriptEngine.eval("String(book.getLocalFile())", bindings)
            )

            val bypass = SafeScriptEngine.evalDetailed(
                "sink.read(book.getLocalFile())",
                bindings
            )
            assertFalse(
                bypass.isSuccess,
                "opaque File must not coerce into an allowed method's File parameter"
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `allowed object capabilities keep beans collections jsoup and response bodies working`() {
        val book = Book(
            bookUrl = "https://example.test/book",
            originName = "book.txt",
            name = "Demo",
            author = "Writer"
        )
        val response = Response.Builder()
            .request(Request.Builder().url("https://example.test/chapter").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("chapter body".toResponseBody("text/plain".toMediaType()))
            .build()
        val bindings = mapOf(
            "book" to book,
            "response" to response,
            "empty" to emptyList<Any>()
        )

        assertEquals(
            "Demo|Writer|Demo",
            SafeScriptEngine.eval(
                "book.name + '|' + book.author + '|' + book.getName()",
                bindings
            )
        )
        assertEquals(
            "a2",
            SafeScriptEngine.eval(
                """
                    var list = new java.util.ArrayList();
                    list.add('a');
                    list.add('b');
                    list.get(0) + list.size()
                """.trimIndent(),
                emptyMap()
            )
        )
        assertEquals(
            "safe",
            SafeScriptEngine.eval(
                "org.jsoup.Jsoup.parse('<p>safe</p>').select('p').text()",
                emptyMap()
            )
        )
        assertEquals(
            "chapter body",
            SafeScriptEngine.eval("response.body().string()", bindings)
        )
        assertEquals(0, SafeScriptEngine.eval("empty.length", bindings))
        assertNull(SafeScriptEngine.eval("empty.getClass()", bindings))
        assertNull(SafeScriptEngine.eval("response.getClass()", bindings))
    }

    @Test
    fun `provider backed crypto capabilities remain usable without exposing provider classes`() {
        assertEquals(
            "kAFQmDzST7DWlj99KOF/cg==",
            SafeScriptEngine.eval(
                """
                    var md = Packages.java.security.MessageDigest.getInstance('MD5');
                    var input = new java.lang.String('abc').getBytes('UTF-8');
                    md.update(input);
                    Packages.java.util.Base64.getEncoder().encodeToString(md.digest())
                """.trimIndent(),
                emptyMap()
            )
        )
        assertEquals(
            "secret",
            SafeScriptEngine.eval(
                """
                    var keyBytes = new java.lang.String('0123456789abcdef').getBytes('UTF-8');
                    var key = new Packages.javax.crypto.spec.SecretKeySpec(keyBytes, 'AES');
                    var cipher = Packages.javax.crypto.Cipher.getInstance('AES/ECB/PKCS5Padding');
                    cipher.init(1, key);
                    var encrypted = cipher.doFinal(new java.lang.String('secret').getBytes('UTF-8'));
                    cipher.init(2, key);
                    new java.lang.String(cipher.doFinal(encrypted), 'UTF-8')
                """.trimIndent(),
                emptyMap()
            )
        )
        assertFalse(
            SafeScriptEngine.evalDetailed(
                "Packages.java.security.MessageDigest.getInstance('MD5').getClass()",
                emptyMap()
            ).isSuccess
        )
        assertEquals(
            "MD5",
            SafeScriptEngine.eval(
                "Packages.java.security.MessageDigest.getInstance('MD5').getAlgorithm()",
                emptyMap()
            )
        )
        assertFalse(
            SafeScriptEngine.evalDetailed(
                "Packages.java.security.MessageDigest.getInstance('MD5').getProvider().getName()",
                emptyMap()
            ).isSuccess,
            "Provider objects must remain opaque to scripts"
        )

        val providerImplementations = listOf(
            MessageDigest.getInstance("MD5").javaClass.name,
            Cipher.getInstance("AES/ECB/PKCS5Padding").javaClass.name
        ).filter { name ->
            name.startsWith("java.security.") ||
                name.startsWith("sun.") ||
                name.startsWith("com.sun.")
        }
        providerImplementations.forEach { className ->
            val path = className.split('.')
                .joinToString(separator = "") { "['$it']" }
            assertEquals(
                "undefined",
                SafeScriptEngine.eval("typeof Packages$path", emptyMap()),
                "$className must stay unresolvable by name"
            )
        }
    }
}
