package com.htmake.reader.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class BookConfigInjectionTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `legacy injection remains idempotent and sandbox view strips it exactly`() {
        val file = tempDir.resolve("chapter.xhtml").toFile()
        val original = "<html><head><title>章</title></head><body><p>正文</p></body></html>"
        file.writeText(original)

        BookConfig.injectJavascriptToEpubChapter(file.absolutePath)
        val injected = file.readText()
        assertTrue(injected.contains(BookConfig.javascriptVersion))
        assertTrue(injected.contains("reader_notify(\"inited\")"))

        BookConfig.injectJavascriptToEpubChapter(file.absolutePath)
        assertEquals(injected, file.readText())
        assertEquals(original, BookConfig.stripInjectedJavascript(injected))
    }
}
