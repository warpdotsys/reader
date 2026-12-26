package io.legado.app.data.entities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class LocalBookPathSafetyTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `local file rejects traversal foreign namespace and absolute outside root`() {
        val work = tempDir.resolve("work").toFile().also { it.mkdirs() }
        val outside = tempDir.resolve("secret.txt").toFile().also { it.writeText("secret") }

        val traversal = localBook(work, "../secret.txt")
        assertFalse(traversal.hasSafeLocalBookLocation())
        assertFalse(traversal.getLocalFile().exists())

        val backslashTraversal = localBook(work, "..\\secret.txt")
        assertFalse(backslashTraversal.hasSafeLocalBookLocation())

        val nestedTraversal = localBook(work, "storage/data/default/../../secret.txt")
        assertFalse(nestedTraversal.hasSafeLocalBookLocation())

        val absoluteOutside = localBook(work, outside.absolutePath)
        assertFalse(absoluteOutside.hasSafeLocalBookLocation())

        val foreignNamespace = localBook(work, "storage/data/other/book/file.txt")
        assertFalse(foreignNamespace.hasSafeLocalBookLocation())

        val allowed = File(work, "storage/data/default/book/file.txt")
        allowed.parentFile.mkdirs()
        allowed.writeText("safe")
        assertTrue(localBook(work, "storage/data/default/book/file.txt").hasSafeLocalBookLocation())
        assertEquals(allowed.canonicalFile, localBook(work, "storage/data/default/book/file.txt").getLocalFile().canonicalFile)

        val legacy = File(work, "localStore/legacy.epub")
        legacy.parentFile.mkdirs()
        legacy.writeText("legacy")
        assertTrue(localBook(work, "localStore/legacy.epub").hasSafeLocalBookLocation())
        assertEquals(legacy.canonicalFile, localBook(work, "localStore/legacy.epub").getLocalFile().canonicalFile)
    }

    @Test
    fun `epub directory layout resolves nested index file`() {
        val work = tempDir.resolve("work").toFile().also { it.mkdirs() }
        val epubDir = File(work, "storage/data/default/book/frag.epub")
        val indexFile = File(epubDir, "index.epub")
        indexFile.parentFile.mkdirs()
        indexFile.writeText("placeholder")

        val book = localBook(work, "storage/data/default/book/frag.epub")
        assertTrue(book.hasSafeLocalBookLocation())
        assertEquals(indexFile.canonicalFile, book.getLocalFile().canonicalFile)
    }

    @Test
    fun `epub root dir resolves relative to work root and supports non OEBPS paths`() {
        val work = tempDir.resolve("work").toFile().also { it.mkdirs() }
        val bookUrl = "storage/data/default/book/frag.epub"
        val container = File(work, "$bookUrl/index/META-INF/container.xml")
        container.parentFile.mkdirs()
        container.writeText(
            """<?xml version="1.0" encoding="UTF-8"?>
            <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="Ops/Sub/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>""".trimIndent()
        )
        val book = localBook(work, bookUrl)
        book.bookUrl = bookUrl

        assertEquals("Ops/Sub", book.getEpubRootDir())

        container.writeText(
            """<?xml version="1.0" encoding="UTF-8"?>
            <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>""".trimIndent()
        )
        assertEquals("", book.getEpubRootDir())
    }

    private fun localBook(work: File, originName: String): Book {
        return Book(
            bookUrl = "local-test-${System.nanoTime()}",
            origin = "loc_book",
            originName = originName,
            name = "local path test",
            author = "test",
        ).apply {
            setRootDir(work.absolutePath)
            setUserNameSpace("default")
        }
    }
}
