package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubCharsetTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `gbk xhtml chapter title and body are decoded from xml declaration`() {
        EpubFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/gbk.epub").toFile().also { it.parentFile.mkdirs() }
        val gbk = Charset.forName("GBK")
        val entries = linkedMapOf(
            "mimetype" to "application/epub+zip".toByteArray(Charsets.UTF_8),
            "META-INF/container.xml" to """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/content.opf" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>GBK 测试</dc:title>
                  </metadata>
                  <manifest>
                    <item id="c1" href="chapter.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="c1"/>
                  </spine>
                </package>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/chapter.xhtml" to """
                <?xml version="1.0" encoding="GBK"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>中文标题</title></head>
                  <body><p>中文正文-GBK-OK</p></body>
                </html>
            """.trimIndent().toByteArray(gbk)
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val book = Book(
            bookUrl = "local-${UUID.randomUUID()}",
            origin = "loc_book",
            originName = file.absolutePath,
            name = "GBK 测试",
            author = "",
            tocUrl = "toc"
        ).apply {
            setUserNameSpace("epub-charset-${UUID.randomUUID()}")
            setRootDir(tempDir.toString())
        }

        val chapters = LocalBook.getChapterList(book)
        assertTrue(chapters.isNotEmpty())
        assertTrue(chapters.first().title.contains("中文标题"), chapters.first().title)
        val content = LocalBook.getContent(book, chapters.first()).orEmpty()
        assertTrue(content.contains("中文正文-GBK-OK"), content)
    }
}
