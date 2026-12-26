package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubCoverPersistenceTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `metadata-only epub does not publish a missing local cover URL`() {
        val file = writeEpub("no-cover.epub", null)
        val book = localBook(file, "cover-empty")

        book.updateFromLocal()

        assertEquals("No Cover", book.name)
        assertEquals("CoverFixture", book.author)
        assertNull(book.coverUrl)
        assertTrue(file.isFile)
    }

    @Test
    fun `embedded epub cover is written before its local URL is exposed`() {
        val coverBytes = Base64.getDecoder().decode(
            "/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////" +
                "2wBDAf//////////////////////////////////////////////////////////////////////////////////////" +
                "wAARCAABAAEDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAb/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/" +
                "9oADAMBAAIQAxAAAAF//8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABBQJ//8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/" +
                "aAAgBAwEBPwF//8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAgBAgEBPwF//8QAFBABAAAAAAAAAAAAAAAAAAAAAP/" +
                "aAAgBAQAGPwJ//8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPyF//9oADAMBAAIAAwAAABD/xAAUEQEAAAAAAAAAAAAAAAAAAAAA/" +
                "9oACAEDAQE/EH//xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oACAECAQE/EH//xAAUEAEAAAAAAAAAAAAAAAAAAAAA/9oACAEBAAE/EH//2Q=="
        )
        val file = writeEpub("with-cover.epub", coverBytes)
        val book = localBook(file, "cover-present")

        book.updateFromLocal()

        assertEquals("With Cover", book.name)
        assertEquals("CoverFixture", book.author)
        assertNotNull(book.coverUrl)
        val relative = book.coverUrl.orEmpty().removePrefix("/").replace("/", File.separator)
        val coverFile = File(File(tempDir.toFile(), "storage"), relative)
        assertTrue(coverFile.isFile)
        assertTrue(coverFile.readBytes().contentEquals(coverBytes))
    }

    private fun localBook(file: File, userNameSpace: String): Book {
        return Book(
            bookUrl = "local-${file.name}",
            origin = "loc_book",
            originName = tempDir.relativize(file.toPath()).toString(),
            name = file.name,
            author = "",
        ).apply {
            setRootDir(tempDir.toString())
            setUserNameSpace(userNameSpace)
        }
    }

    private fun writeEpub(name: String, coverBytes: ByteArray?): File {
        val file = tempDir.resolve("localStore").resolve(name).toFile().also {
            it.parentFile.mkdirs()
        }
        val coverManifest = if (coverBytes == null) {
            ""
        } else {
            """<item id="cover" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/>"""
        }
        val coverMeta = if (coverBytes == null) {
            ""
        } else {
            """<meta name="cover" content="cover"/>"""
        }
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
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>${if (coverBytes == null) "No Cover" else "With Cover"}</dc:title>
                    <dc:creator>CoverFixture</dc:creator>
                    $coverMeta
                  </metadata>
                  <manifest>
                    <item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/>
                    $coverManifest
                  </manifest>
                  <spine><itemref idref="chapter"/></spine>
                </package>
            """.trimIndent(),
            "OEBPS/chapter.xhtml" to
                "<html><head><title>Chapter One</title></head><body><p>正文</p></body></html>",
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entryName, value) in entries) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            if (coverBytes != null) {
                zip.putNextEntry(ZipEntry("OEBPS/cover.jpg"))
                zip.write(coverBytes)
                zip.closeEntry()
            }
        }
        return file
    }
}
