package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Path
import java.util.UUID

class LocalBookEdgeCasesTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `utf8 bom txt skips bom in auto chapter detection and content offsets`() {
        val file = localStoreFile("bom.txt")
        val content = "第一章 开始\n段落一\n第二章 继续\n段落二\n"
        file.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + content.toByteArray(Charsets.UTF_8))
        val book = localBook(file)

        val chapters = LocalBook.getChapterList(book)

        assertEquals(listOf("第一章 开始", "第二章 继续"), chapters.map { it.title })
        assertTrue(book.tocUrl.isNotBlank())
        assertEquals(3L, chapters.first().start)
        val firstContent = LocalBook.getContent(book, chapters.first()).orEmpty()
        assertTrue(firstContent.contains("段落一"), firstContent)
        assertFalse(firstContent.contains("第一章"), firstContent)
        assertFalse(firstContent.contains("\uFEFF"), firstContent)
        assertTrue(LocalBook.getContent(book, chapters.last()).orEmpty().contains("段落二"))
    }

    @Test
    fun `bom txt with preface keeps preface and chapter byte offsets aligned`() {
        val file = localStoreFile("bom-preface.txt")
        val content = "卷首内容\n第一章 开始\n正文一\n"
        file.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + content.toByteArray(Charsets.UTF_8))
        val book = localBook(file, tocUrl = "第[一二]+章.*")

        val chapters = LocalBook.getChapterList(book)

        assertEquals(listOf("前言", "第一章 开始"), chapters.map { it.title })
        assertNotNull(chapters[0].end)
        assertEquals(3L, chapters[0].start)
        assertEquals(chapters[0].end, chapters[1].start)
        val preface = LocalBook.getContent(book, chapters[0]).orEmpty()
        assertTrue(preface.contains("卷首内容"), preface)
        assertFalse(preface.contains("\uFEFF"), preface)
        val first = LocalBook.getContent(book, chapters[1]).orEmpty()
        assertTrue(first.contains("正文一"), first)
        assertFalse(first.contains("第一章"), first)
    }

    @Test
    fun `utf16 bom txt detects encoding and keeps chapter offsets aligned`() {
        val content = "第一章 开始\n段落一\n第二章 继续\n段落二\n"
        listOf(
            Triple("utf16le.txt", Charsets.UTF_16LE, byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
            Triple("utf16be.txt", Charsets.UTF_16BE, byteArrayOf(0xFE.toByte(), 0xFF.toByte()))
        ).forEach { (name, charset, bom) ->
            val file = localStoreFile(name)
            file.writeBytes(bom + content.toByteArray(charset))
            val book = localBook(file)

            val chapters = LocalBook.getChapterList(book)

            assertEquals(listOf("第一章 开始", "第二章 继续"), chapters.map { it.title }, name)
            assertEquals(2L, chapters.first().start, name)
            val firstContent = LocalBook.getContent(book, chapters.first()).orEmpty()
            assertTrue(firstContent.contains("段落一"), "$name: $firstContent")
            assertFalse(firstContent.contains("第一章"), "$name: $firstContent")
            assertTrue(LocalBook.getContent(book, chapters.last()).orEmpty().contains("段落二"), name)
        }
    }

    @Test
    fun `txt volume titles are marked and chapter titles and blank volumes are cleaned`() {
        val file = localStoreFile("volumes.txt")
        file.writeText(
            """
            卷首内容
            第一卷 风起
            第一章 开始
            段落一
            第二章 继续
            段落二
            第二卷 云涌
            第三章 最终
            段落三
            """.trimIndent() + "\n",
            Charsets.UTF_8
        )
        val book = localBook(file, tocUrl = "^(?:第.*(?:卷|章).*)$")

        val chapters = LocalBook.getChapterList(book)

        assertEquals(
            listOf("前言", "第一卷 风起", "第一章 开始", "第二章 继续", "第二卷 云涌", "第三章 最终"),
            chapters.map { it.title }
        )
        assertEquals(listOf(false, true, false, false, true, false), chapters.map { it.isVolume })
        assertEquals("", LocalBook.getContent(book, chapters[1]).orEmpty())
        assertEquals("", LocalBook.getContent(book, chapters[4]).orEmpty())
        val firstChapter = LocalBook.getContent(book, chapters[2]).orEmpty()
        val secondChapter = LocalBook.getContent(book, chapters[3]).orEmpty()
        assertTrue(firstChapter.startsWith("　　"), firstChapter)
        assertTrue(firstChapter.contains("段落一"), firstChapter)
        assertFalse(firstChapter.contains("第一章"), firstChapter)
        assertTrue(secondChapter.contains("段落二"), secondChapter)
        assertFalse(secondChapter.contains("第二卷"), secondChapter)
        val lastChapter = LocalBook.getContent(book, chapters[5]).orEmpty()
        assertTrue(lastChapter.contains("段落三"), lastChapter)
        assertFalse(lastChapter.contains("第三章"), lastChapter)
    }

    @Test
    fun `missing local txt raises readable file-not-found from chapter and content readers`() {
        val file = tempDir.resolve("localStore/missing.txt").toFile()
        val book = localBook(file)

        val chapterError = assertThrows(FileNotFoundException::class.java) {
            LocalBook.getChapterList(book)
        }
        assertTrue(chapterError.message.orEmpty().contains("文件不存在"), chapterError.message)
        val contentError = assertThrows(FileNotFoundException::class.java) {
            LocalBook.getContent(book, BookChapter(start = 0, end = 1, title = "x"))
        }
        assertTrue(contentError.message.orEmpty().contains("文件不存在"), contentError.message)
    }

    @Test
    fun `pdf outline recursively enumerates nested entries and preserves inclusive page ranges`() {
        PdfFile.clearCacheForTests()
        val file = localStoreFile("nested-outline.pdf")
        createPdf(file, pages = 6) { document ->
            val outline = PDDocumentOutline()
            val volume = outlineItem("卷一", document, 0)
            outline.addFirst(volume)
            val chapterOne = outlineItem("第一章", document, 1)
            volume.addLast(chapterOne)
            chapterOne.addLast(outlineItem("第一节", document, 2))
            volume.addLast(outlineItem("第二章", document, 3))
            outline.addLast(outlineItem("卷二", document, 5))
            document.documentCatalog.documentOutline = outline
        }
        val book = localBook(file, tocUrl = "outline")

        val chapters = LocalBook.getChapterList(book)

        assertEquals(listOf("卷一", "第一章", "第一节", "第二章", "卷二"), chapters.map { it.title })
        assertEquals(listOf(0L, 1L, 2L, 3L, 5L), chapters.map { it.start })
        assertEquals(listOf(0L, 1L, 2L, 4L, 5L), chapters.map { it.end })
    }

    @Test
    fun `pdf outline prepends leading pages before the first outline destination`() {
        PdfFile.clearCacheForTests()
        val file = localStoreFile("leading-pdf.pdf")
        createPdf(file, pages = 5) { document ->
            val outline = PDDocumentOutline()
            outline.addFirst(outlineItem("正文甲", document, 2))
            outline.addLast(outlineItem("正文乙", document, 4))
            document.documentCatalog.documentOutline = outline
        }
        val book = localBook(file, tocUrl = "outline")

        val chapters = LocalBook.getChapterList(book)

        assertEquals(listOf("首章", "正文甲", "正文乙"), chapters.map { it.title })
        assertEquals(listOf(0L, 2L, 4L), chapters.map { it.start })
        assertEquals(listOf(1L, 3L, 4L), chapters.map { it.end })
    }

    private fun localStoreFile(name: String): File {
        return tempDir.resolve("localStore").resolve(name).toFile().also { it.parentFile.mkdirs() }
    }

    private fun localBook(file: File, tocUrl: String = ""): Book {
        return Book(
            bookUrl = "local-${UUID.randomUUID()}",
            origin = "loc_book",
            originName = file.absolutePath,
            name = "本地边界测试",
            author = "",
            tocUrl = tocUrl
        ).apply {
            setUserNameSpace("local-edge-${UUID.randomUUID()}")
            setRootDir(tempDir.toString())
        }
    }

    private fun createPdf(file: File, pages: Int, configure: (PDDocument) -> Unit) {
        PDDocument().use { document ->
            repeat(pages) { document.addPage(PDPage()) }
            configure(document)
            document.save(file)
        }
    }

    private fun outlineItem(title: String, document: PDDocument, page: Int): PDOutlineItem {
        return PDOutlineItem().apply {
            this.title = title
            destination = PDPageFitDestination().apply { setPage(document.getPage(page)) }
        }
    }
}
