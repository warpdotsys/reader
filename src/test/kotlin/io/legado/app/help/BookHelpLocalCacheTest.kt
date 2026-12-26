package io.legado.app.help

import io.legado.app.data.entities.Book
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.LocalBook
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookHelpLocalCacheTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `local epub content disk cache is reused after source disappears and can be cleared`() {
        EpubFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/cache.epub").toFile().also { it.parentFile.mkdirs() }
        createEpub(file)
        val book = Book(
            bookUrl = "local-${UUID.randomUUID()}",
            origin = "loc_book",
            originName = file.absolutePath,
            name = "缓存测试",
            author = "",
            tocUrl = "toc"
        ).apply {
            setUserNameSpace("book-help-cache-${UUID.randomUUID()}")
            setRootDir(tempDir.toString())
        }
        val chapter = LocalBook.getChapterList(book).first()

        val first = BookHelp.getContent(book, chapter).orEmpty()
        val cacheFile = File(BookHelp.getBookCacheDir(book), "0.txt")

        assertTrue(first.contains("缓存正文"))
        assertTrue(cacheFile.isFile, "expected local chapter cache file ${cacheFile.absolutePath}")
        file.delete()
        EpubFile.clearCacheForTests()
        val cached = BookHelp.getContent(book, chapter).orEmpty()
        assertEquals(first, cached)

        BookHelp.clearContentCache(book)
        assertFalse(cacheFile.exists(), "clearContentCache should remove numeric chapter cache files")
    }

    private fun createEpub(file: File) {
        val entries = linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
            """.trimIndent(),
            "OEBPS/content.opf" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>缓存测试</dc:title>
                  </metadata>
                  <manifest>
                    <item id="ch" href="chapter.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="ch"/></spine>
                </package>
            """.trimIndent(),
            "OEBPS/chapter.xhtml" to
                "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>缓存章节</title></head>" +
                    "<body><p>缓存正文</p></body></html>"
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, value) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
