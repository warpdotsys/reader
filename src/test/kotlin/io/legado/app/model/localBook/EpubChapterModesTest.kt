package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubChapterModesTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `all six epub chapter modes keep declared order and title precedence`() {
        EpubFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/modes.epub").toFile().also {
            it.parentFile.mkdirs()
        }
        createAmbiguousEpub(file)
        val book = epubBook(file)

        fun resolve(mode: String, emptyDefault: Boolean = false): List<String> {
            book.tocUrl = if (emptyDefault) "" else mode
            return LocalBook.getChapterList(book).map { it.title }
        }

        assertEquals(listOf("Toc One", "Toc Two"), resolve("toc"))
        assertEquals(listOf("Spine Two", "Spine One"), resolve("spin"))
        assertEquals(listOf("Spine Two", "Spine One"), resolve("spin+toc"))
        assertEquals(listOf("Toc Two", "Toc One"), resolve("spin<toc"))
        assertEquals(listOf("Toc One", "Toc Two"), resolve("toc+spin"))
        assertEquals(listOf("Spine One", "Spine Two"), resolve("toc<spin"))
        assertEquals(listOf("Spine Two", "Spine One"), resolve("ignored", emptyDefault = true))
    }

    private fun epubBook(file: File): Book {
        return Book(
            bookUrl = "local-${UUID.randomUUID()}",
            origin = "loc_book",
            originName = file.absolutePath,
            name = "目录模式",
            author = "",
            tocUrl = "toc"
        ).apply {
            setUserNameSpace("epub-modes-${UUID.randomUUID()}")
            setRootDir(tempDir.toString())
        }
    }

    private fun createAmbiguousEpub(file: File) {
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
                    <dc:title>目录模式</dc:title>
                  </metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="chapter2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="c2"/>
                    <itemref idref="c1"/>
                  </spine>
                </package>
            """.trimIndent(),
            "OEBPS/toc.ncx" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                  <navMap>
                    <navPoint id="n1" playOrder="1">
                      <navLabel><text>Toc One</text></navLabel>
                      <content src="chapter1.xhtml"/>
                    </navPoint>
                    <navPoint id="n2" playOrder="2">
                      <navLabel><text>Toc Two</text></navLabel>
                      <content src="chapter2.xhtml"/>
                    </navPoint>
                  </navMap>
                </ncx>
            """.trimIndent(),
            "OEBPS/chapter1.xhtml" to
                "<html><head><title>Spine One</title></head><body><p>one</p></body></html>",
            "OEBPS/chapter2.xhtml" to
                "<html><head><title>Spine Two</title></head><body><p>two</p></body></html>"
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
