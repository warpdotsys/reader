package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import me.ag2s.umdlib.domain.UmdBook
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Paths
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

class LocalBookFormatsTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `txt detects encoding splits chapters and reads chapter bodies`() {
        val file = tempDir.resolve("sample.txt").toFile()
        file.writeText(
            "前言\n第一章 开始\n正文一\n第二章 继续\n正文二\n",
            Charsets.UTF_8
        )
        val book = localBook(
            fileName = file.absolutePath,
            name = "文本测试",
            tocUrl = "第[一二]+章.*"
        )

        val chapters = LocalBook.getChapterList(book)

        assertEquals(listOf("前言", "第一章 开始", "第二章 继续"), chapters.map { it.title })
        assertNotNull(book.charset)
        val content = LocalBook.getContent(book, chapters[1]).orEmpty()
        assertTrue(content.contains("正文一"), content)
        assertFalse(content.contains("第二章"), content)
    }

    @Test
    fun `txt long chapter split follows persisted read config`() {
        val file = tempDir.resolve("long-chapter.txt").toFile()
        file.writeText(
            buildString {
                append("第一章 超长\n")
                repeat(90) {
                    append("content-")
                    append("a".repeat(1200))
                    append('\n')
                }
                append("第二章 下一章\n短正文\n")
            },
            Charsets.UTF_8
        )
        val enabledBook = localBook(
            fileName = file.absolutePath,
            name = "长文",
            tocUrl = "第[一二]+章.*"
        )
        val enabledChapters = LocalBook.getChapterList(enabledBook)
        assertTrue(enabledChapters.size > 2, enabledChapters.joinToString(",") { it.title })
        assertEquals("第一章 超长", enabledChapters.first().title)
        assertTrue(enabledChapters.first().isVolume)
        assertEquals("第一章 超长(1)", enabledChapters[1].title)
        assertEquals("第二章 下一章", enabledChapters.last().title)
        assertEquals("", LocalBook.getContent(enabledBook, enabledChapters.first()).orEmpty())
        val firstSplit = LocalBook.getContent(enabledBook, enabledChapters[1]).orEmpty()
        assertTrue(firstSplit.contains("content-"))
        assertFalse(firstSplit.contains("第二章"))

        val disabledBook = localBook(
            fileName = file.absolutePath,
            name = "长文",
            tocUrl = "第[一二]+章.*"
        ).apply {
            readConfig = Book.ReadConfig(splitLongChapter = false)
        }
        val disabledChapters = LocalBook.getChapterList(disabledBook)
        assertEquals(listOf("第一章 超长", "第二章 下一章"), disabledChapters.map { it.title })

        val legacy = Book.fromJson(
            """{"bookUrl":"legacy-book","tocUrl":"","name":"旧配置","readConfig":{}}"""
        ).getOrThrow()
        assertTrue(legacy.getSplitLongChapter())
        val converted = Book.Converters().stringToReadConfig(
            Book.Converters().readConfigToString(Book.ReadConfig(splitLongChapter = false))
        ).getOrThrow()
        assertFalse(converted!!.splitLongChapter)
    }

    @Test
    fun `cbz parses ComicInfo cover and sorted image chapters`() {
        val file = tempDir.resolve("localStore/sample.cbz").toFile()
        file.parentFile.mkdirs()
        createZip(
            file,
            linkedMapOf(
                "ComicInfo.xml" to
                    "<ComicInfo><Title>画册测试</Title><Writer>画手乙</Writer></ComicInfo>",
                "02.jpg" to "jpeg-bytes",
                "01.png" to "png-bytes"
            )
        )
        val book = localBook(file.absolutePath, name = "fallback")
        book.setRootDir(tempDir.toString())

        val chapters = LocalBook.getChapterList(book)
        CbzFile.upBookInfo(book)

        assertEquals(listOf("01.png", "02.jpg"), chapters.map { it.title })
        assertEquals("画册测试", book.name)
        assertEquals("画手乙", book.author)
        assertNotNull(book.coverUrl)
        assertTrue(
            File(tempDir.resolve("storage").toFile(), "assets").walkTopDown().any {
                it.isFile && it.name.endsWith(".jpg")
            },
            "cover file was not cached under the temporary work root"
        )
    }

    @Test
    fun `cbz rejects traversal entries before exposing chapters`() {
        val file = tempDir.resolve("localStore/unsafe.cbz").toFile()
        file.parentFile.mkdirs()
        createZip(
            file,
            linkedMapOf(
                "../escape.jpg" to "unsafe",
                "01.png" to "png-bytes"
            )
        )
        val book = localBook(file.absolutePath, name = "unsafe")
        book.setRootDir(tempDir.toString())

        val failure = runCatching { LocalBook.getChapterList(book) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException, failure?.toString())
        assertFalse(tempDir.resolve("escape.jpg").toFile().exists())
    }

    @Test
    fun `pdf page mode enumerates pages and preserves page bounds`() {
        val file = tempDir.resolve("localStore/sample.pdf").toFile()
        file.parentFile.mkdirs()
        PDDocument().use { document ->
            repeat(3) { document.addPage(PDPage()) }
            document.save(file)
        }
        val book = localBook(file.absolutePath, name = "PDF测试")

        val chapters = LocalBook.getChapterList(book)

        assertEquals(listOf("output-0.png", "output-1.png", "output-2.png"), chapters.map { it.title })
        assertEquals(listOf(0L, 1L, 2L), chapters.map { it.start })
        assertEquals(listOf(0L, 1L, 2L), chapters.map { it.end })
        assertEquals(3, book.totalChapterNum)
    }

    @Test
    fun `pdf parses metadata extracts page text and renders cover`() {
        PdfFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/metadata.pdf").toFile()
        file.parentFile.mkdirs()
        PDDocument().use { document ->
            document.documentInformation = PDDocumentInformation().apply {
                title = "PDF 元数据"
                author = "PDF 作者"
                subject = "PDF 简介"
                keywords = "固件,测试"
            }
            val first = PDPage().also(document::addPage)
            PDPageContentStream(document, first).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(40f, 700f)
                stream.showText("First PDF page")
                stream.endText()
            }
            val second = PDPage().also(document::addPage)
            PDPageContentStream(document, second).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(40f, 700f)
                stream.showText("Second PDF page")
                stream.endText()
            }
            document.save(file)
        }
        val book = localBook(file.absolutePath, name = "", tocUrl = "page")
        book.setRootDir(tempDir.toString())

        val chapters = LocalBook.getChapterList(book)
        book.updateFromLocal()

        assertEquals("PDF 元数据", book.name)
        assertEquals("PDF 作者", book.author)
        assertEquals("PDF 简介", book.intro)
        val metadata = PdfFile.cachedInfoForTests(book)
        assertEquals("PDF 元数据", metadata?.get("Title"))
        assertEquals("PDF 作者", metadata?.get("Author"))
        assertEquals("固件,测试", metadata?.get("Keywords"))
        assertEquals(2, metadata?.get("PageCount"))
        val firstText = LocalBook.getContent(book, chapters[0]).orEmpty()
        val secondText = LocalBook.getContent(book, chapters[1]).orEmpty()
        assertTrue(firstText.contains("First PDF page"), firstText)
        assertFalse(firstText.contains("Second PDF page"), firstText)
        assertTrue(secondText.contains("Second PDF page"), secondText)

        val coverRelative = book.coverUrl.orEmpty().trimStart('/')
        val coverFile = Paths.get(
            tempDir.toString(),
            "storage",
            *coverRelative.split('/').toTypedArray()
        ).toFile()
        assertTrue(coverFile.isFile && coverFile.length() > 0L, "missing PDF cover")
        val cover = ImageIO.read(coverFile)
        assertNotNull(cover)
        assertEquals(800, cover.width)
        assertTrue(cover.height > 0)
        cover.flush()
    }

    @Test
    fun `epub reads metadata toc chapters and first chapter content`() {
        val file = tempDir.resolve("localStore/sample.epub").toFile()
        file.parentFile.mkdirs()
        createZip(file, epubEntries())
        val book = localBook(file.absolutePath, name = "fallback", tocUrl = "toc")
        book.setRootDir(tempDir.toString())

        val chapters = LocalBook.getChapterList(book)
        EpubFile.upBookInfo(book)
        val content = LocalBook.getContent(book, chapters.first()).orEmpty()

        assertEquals(listOf("第一章 EPUB", "第二章 EPUB"), chapters.map { it.title })
        assertEquals("EPUB 测试", book.name)
        assertEquals("作者乙", book.author)
        assertEquals("简介乙", book.intro)
        assertTrue(content.contains("第一章正文"), content)
    }

    @Test
    fun `local formats honor reverse toc while keeping content bound to each chapter`() {
        val reverseConfig = Book.ReadConfig(reverseToc = true)

        val txtFile = tempDir.resolve("reverse.txt").toFile()
        txtFile.writeText(
            "前言\n第一章 开始\n正文一\n第二章 继续\n正文二\n",
            Charsets.UTF_8
        )
        val txtBook = localBook(
            fileName = txtFile.absolutePath,
            name = "反向文本",
            tocUrl = "第[一二]+章.*"
        ).apply {
            readConfig = reverseConfig
        }
        val txtChapters = LocalBook.getChapterList(txtBook)
        assertEquals(listOf("第二章 继续", "第一章 开始", "前言"), txtChapters.map { it.title })
        assertEquals(listOf(0, 1, 2), txtChapters.map { it.index })
        assertTrue(LocalBook.getContent(txtBook, txtChapters[0]).orEmpty().contains("正文二"))
        assertTrue(LocalBook.getContent(txtBook, txtChapters[1]).orEmpty().contains("正文一"))

        val epubFile = tempDir.resolve("localStore/reverse.epub").toFile()
        epubFile.parentFile.mkdirs()
        createZip(epubFile, epubEntries())
        val epubBook = localBook(epubFile.absolutePath, name = "反向 EPUB", tocUrl = "toc").apply {
            readConfig = reverseConfig
        }
        val epubChapters = LocalBook.getChapterList(epubBook)
        assertEquals(listOf("第二章 EPUB", "第一章 EPUB"), epubChapters.map { it.title })
        assertEquals(listOf(0, 1), epubChapters.map { it.index })
        assertTrue(LocalBook.getContent(epubBook, epubChapters[0]).orEmpty().contains("第二章正文"))
        assertTrue(LocalBook.getContent(epubBook, epubChapters[1]).orEmpty().contains("第一章正文"))

        val pdfFile = tempDir.resolve("localStore/reverse.pdf").toFile()
        pdfFile.parentFile.mkdirs()
        PDDocument().use { document ->
            listOf("First reversed page", "Second reversed page").forEach { text ->
                val page = PDPage().also(document::addPage)
                PDPageContentStream(document, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 12f)
                    stream.newLineAtOffset(40f, 700f)
                    stream.showText(text)
                    stream.endText()
                }
            }
            document.save(pdfFile)
        }
        val pdfBook = localBook(pdfFile.absolutePath, name = "反向 PDF", tocUrl = "page").apply {
            readConfig = reverseConfig
            setRootDir(tempDir.toString())
        }
        val pdfChapters = LocalBook.getChapterList(pdfBook)
        assertEquals(listOf("output-1.png", "output-0.png"), pdfChapters.map { it.title })
        assertEquals(listOf(0, 1), pdfChapters.map { it.index })
        assertTrue(LocalBook.getContent(pdfBook, pdfChapters[0]).orEmpty().contains("Second reversed page"))
        assertTrue(LocalBook.getContent(pdfBook, pdfChapters[1]).orEmpty().contains("First reversed page"))

        val cbzFile = tempDir.resolve("localStore/reverse.cbz").toFile()
        cbzFile.parentFile.mkdirs()
        createZip(
            cbzFile,
            linkedMapOf(
                "ComicInfo.xml" to "<ComicInfo><Title>反向画册</Title></ComicInfo>",
                "02.jpg" to "jpeg-bytes",
                "01.png" to "png-bytes"
            )
        )
        val cbzBook = localBook(cbzFile.absolutePath, name = "反向 CBZ").apply {
            readConfig = reverseConfig
        }
        val cbzChapters = LocalBook.getChapterList(cbzBook)
        assertEquals(listOf("02.jpg", "01.png"), cbzChapters.map { it.title })
        assertEquals(listOf(0, 1), cbzChapters.map { it.index })
        assertEquals("02.jpg", Jsoup.parse(LocalBook.getContent(cbzBook, cbzChapters[0])).selectFirst("img")!!.attr("src"))
        assertEquals("01.png", Jsoup.parse(LocalBook.getContent(cbzBook, cbzChapters[1])).selectFirst("img")!!.attr("src"))
    }

    @Test
    fun `epub resolves encoded relative images and xlink resources`() {
        EpubFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/images.epub").toFile()
        file.parentFile.mkdirs()
        createZip(file, epubEntries())
        val book = localBook(file.absolutePath, name = "fallback", tocUrl = "toc")
        book.setRootDir(tempDir.toString())

        val chapters = LocalBook.getChapterList(book)
        val html = LocalBook.getContent(book, chapters.first()).orEmpty()
        val images = Jsoup.parseBodyFragment(html).select("img")

        assertEquals(2, images.size, html)
        val sources = images.map { it.attr("src") }
        assertTrue(sources.any { it.endsWith("pic one.png") || it.endsWith("pic%20one.png") }, html)
        assertTrue(sources.any { it.endsWith("中文图.png") || it.endsWith("%E4%B8%AD%E6%96%87%E5%9B%BE.png") }, html)
        val bytes = sources.map { source ->
            EpubFile.getImage(book, "../$source?cache=1#fragment")?.use { it.readBytes() }
        }
        assertEquals(listOf("png-one", "png-two"), bytes.map { it?.decodeToString() })
        assertNull(EpubFile.getImage(book, "../../../../etc/passwd"))
    }

    @Test
    fun `epub cache keeps concurrent books isolated`() {
        EpubFile.clearCacheForTests()
        val fileA = tempDir.resolve("localStore/book-a.epub").toFile().also {
            it.parentFile.mkdirs()
            createZip(it, epubEntries(title = "甲书", chapterOneBody = "<p>甲书正文</p>"))
        }
        val fileB = tempDir.resolve("localStore/book-b.epub").toFile().also {
            createZip(it, epubEntries(title = "乙书", chapterOneBody = "<p>乙书正文</p>"))
        }
        val bookA = localBook(fileA.absolutePath, name = "A", tocUrl = "toc").apply {
            setRootDir(tempDir.toString())
        }
        val bookB = localBook(fileB.absolutePath, name = "B", tocUrl = "toc").apply {
            setRootDir(tempDir.toString())
        }
        val chapterA = LocalBook.getChapterList(bookA).first()
        val chapterB = LocalBook.getChapterList(bookB).first()
        assertEquals(2, EpubFile.cachedInstanceCountForTests())

        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = (0 until 12).map { index ->
                pool.submit<String> {
                    if (index % 2 == 0) {
                        LocalBook.getContent(bookA, chapterA).orEmpty()
                    } else {
                        LocalBook.getContent(bookB, chapterB).orEmpty()
                    }
                }
            }
            futures.forEachIndexed { index, future ->
                val content = future.get()
                assertTrue(content.contains(if (index % 2 == 0) "甲书正文" else "乙书正文"), content)
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(2, EpubFile.cachedInstanceCountForTests())
    }

    @Test
    fun `cbz engine content and cache isolate multiple books`() {
        CbzFile.clearCacheForTests()
        val fileA = tempDir.resolve("localStore/cbz-a.cbz").toFile().also {
            it.parentFile.mkdirs()
            createZip(
                it,
                linkedMapOf(
                    "ComicInfo.xml" to "<ComicInfo><Title>画册甲</Title><Writer>作者甲</Writer></ComicInfo>",
                    "01 page.jpg" to "a"
                )
            )
        }
        val fileB = tempDir.resolve("localStore/cbz-b.cbz").toFile().also {
            createZip(
                it,
                linkedMapOf(
                    "ComicInfo.xml" to "<ComicInfo><Title>画册乙</Title><Writer>作者乙</Writer></ComicInfo>",
                    "cover.png" to "b"
                )
            )
        }
        val bookA = localBook(fileA.absolutePath, name = "A").apply { setRootDir(tempDir.toString()) }
        val bookB = localBook(fileB.absolutePath, name = "B").apply { setRootDir(tempDir.toString()) }
        val chapterA = LocalBook.getChapterList(bookA).first()
        val chapterB = LocalBook.getChapterList(bookB).first()
        CbzFile.upBookInfo(bookA)
        CbzFile.upBookInfo(bookB)
        CbzFile.upBookInfo(bookA)

        assertEquals("画册甲", bookA.name)
        assertEquals("作者甲", bookA.author)
        assertEquals("画册乙", bookB.name)
        assertEquals("作者乙", bookB.author)
        assertEquals(2, CbzFile.cachedInstanceCountForTests())
        val html = CbzFile.getContent(bookA, chapterA).orEmpty()
        val image = Jsoup.parseBodyFragment(html).selectFirst("img")
        assertNotNull(image)
        assertEquals("01%20page.jpg", image!!.attr("src"))
        assertEquals("画册甲 01 page.jpg", image.attr("alt"))
        val imageB = Jsoup.parseBodyFragment(
            CbzFile.getContent(bookB, chapterB).orEmpty()
        ).selectFirst("img")
        assertNotNull(imageB)
        assertEquals("cover.png", imageB!!.attr("src"))
        assertEquals("", CbzFile.getContent(bookB, chapterB.copy(url = "../escape.jpg")).orEmpty())
    }

    @Test
    fun `umd parses metadata chapters reverse order and content`() {
        UmdFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/sample.umd").toFile()
        file.parentFile.mkdirs()
        createUmd(
            file,
            title = "UMD 测试书",
            author = "UMD 作者",
            bookType = "都市",
            chapters = linkedMapOf(
                "UMD 第一章" to "UMD 第一章正文",
                "UMD 第二章" to "UMD 第二章正文"
            )
        )
        val book = localBook(file.absolutePath, name = "fallback").apply {
            setUserNameSpace("umd-main")
        }
        book.setRootDir(tempDir.toString())

        val chapters = LocalBook.getChapterList(book)
        UmdFile.upBookInfo(book)

        assertEquals(listOf("UMD 第一章", "UMD 第二章"), chapters.map { it.title })
        assertEquals("UMD 测试书", book.name)
        assertEquals("UMD 作者", book.author)
        assertEquals("都市", book.kind)
        assertTrue(LocalBook.getContent(book, chapters[0]).orEmpty().contains("UMD 第一章正文"))
        assertTrue(LocalBook.getContent(book, chapters[1]).orEmpty().contains("UMD 第二章正文"))

        val reverseBook = localBook(file.absolutePath, name = "fallback").apply {
            setUserNameSpace("umd-main")
            readConfig = Book.ReadConfig(reverseToc = true)
        }
        val reverseChapters = LocalBook.getChapterList(reverseBook)
        assertEquals(listOf("UMD 第二章", "UMD 第一章"), reverseChapters.map { it.title })
        assertTrue(LocalBook.getContent(reverseBook, reverseChapters[0]).orEmpty().contains("UMD 第二章正文"))
        assertTrue(LocalBook.getContent(reverseBook, reverseChapters[1]).orEmpty().contains("UMD 第一章正文"))
    }

    @Test
    fun `umd replaces same path content and isolates cached books`() {
        UmdFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/replace.umd").toFile()
        file.parentFile.mkdirs()
        createUmd(
            file,
            title = "旧 UMD",
            author = "旧作者",
            bookType = "旧类",
            chapters = linkedMapOf("旧章" to "旧正文")
        )
        val first = localBook(file.absolutePath, name = "fallback").apply {
            setUserNameSpace("umd-replace")
        }
        first.setRootDir(tempDir.toString())
        val firstChapter = LocalBook.getChapterList(first).single()
        assertTrue(LocalBook.getContent(first, firstChapter).orEmpty().contains("旧正文"))

        createUmd(
            file,
            title = "新 UMD",
            author = "新作者",
            bookType = "新类",
            chapters = linkedMapOf("新章" to "新正文-内容更长")
        )
        val replacement = localBook(file.absolutePath, name = "fallback").apply {
            bookUrl = first.bookUrl
            setUserNameSpace("umd-replace")
        }
        replacement.setRootDir(tempDir.toString())
        val replacementChapter = LocalBook.getChapterList(replacement).single()
        UmdFile.upBookInfo(replacement)

        assertEquals("新 UMD", replacement.name)
        assertEquals("新作者", replacement.author)
        assertEquals("新章", replacementChapter.title)
        assertTrue(LocalBook.getContent(replacement, replacementChapter).orEmpty().contains("新正文-内容更长"))
        assertEquals(2, UmdFile.cachedInstanceCountForTests())
    }

    @Test
    fun `umd rejects corrupt header with IOException`() {
        UmdFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/broken.umd").toFile()
        file.parentFile.mkdirs()
        file.writeBytes("not a umd".toByteArray())
        val book = localBook(file.absolutePath, name = "broken").apply {
            setUserNameSpace("umd-broken")
        }

        val failure = runCatching { LocalBook.getChapterList(book) }.exceptionOrNull()

        assertTrue(failure is IOException, failure?.toString())
    }

    private fun localBook(
        fileName: String,
        name: String,
        tocUrl: String = ""
    ): Book = Book(
        bookUrl = "local-${UUID.randomUUID()}",
        origin = "loc_book",
        originName = fileName,
        name = name,
        author = "",
        tocUrl = tocUrl
    ).apply {
        setUserNameSpace("local-format-${UUID.randomUUID()}")
        setRootDir(tempDir.toString())
    }

    private fun createZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    private fun createUmd(
        file: File,
        title: String,
        author: String,
        bookType: String,
        chapters: Map<String, String>
    ) {
        val umd = UmdBook()
        umd.header.title = title
        umd.header.author = author
        umd.header.bookType = bookType
        chapters.forEach { (chapterTitle, content) ->
            umd.chapters.addChapter(chapterTitle, content)
        }
        file.outputStream().use { umd.buildUmd(it) }
    }

    private fun epubEntries(
        title: String = "EPUB 测试",
        chapterOneBody: String = "<p>第一章正文</p>"
    ): Map<String, String> = linkedMapOf(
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
            <package xmlns="http://www.idpf.org/2007/opf" unique-identifier="BookId" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>$title</dc:title>
                <dc:creator>作者乙</dc:creator>
                <dc:identifier id="BookId">urn:uuid:fixture</dc:identifier>
                <dc:description>简介乙</dc:description>
              </metadata>
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="chapter2.xhtml" media-type="application/xhtml+xml"/>
                <item id="img1" href="Images/pic%20one.png" media-type="image/png"/>
                <item id="img2" href="Images/%E4%B8%AD%E6%96%87%E5%9B%BE.png" media-type="image/png"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="c1"/>
                <itemref idref="c2"/>
              </spine>
            </package>
        """.trimIndent(),
        "OEBPS/toc.ncx" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <head><meta name="dtb:uid" content="urn:uuid:fixture"/></head>
              <docTitle><text>$title</text></docTitle>
              <navMap>
                <navPoint id="n1" playOrder="1">
                  <navLabel><text>第一章 EPUB</text></navLabel>
                  <content src="chapter1.xhtml"/>
                </navPoint>
                <navPoint id="n2" playOrder="2">
                  <navLabel><text>第二章 EPUB</text></navLabel>
                  <content src="chapter2.xhtml"/>
                </navPoint>
              </navMap>
            </ncx>
        """.trimIndent(),
        "OEBPS/chapter1.xhtml" to
            "<html xmlns='http://www.w3.org/1999/xhtml' xmlns:xlink='http://www.w3.org/1999/xlink'>" +
                "<head><title>第一章</title></head><body><h1>第一章 EPUB</h1>$chapterOneBody" +
                "<img src='../Images/pic%20one.png?cache=1#frag'/>" +
                "<svg><image xlink:href='../Images/%E4%B8%AD%E6%96%87%E5%9B%BE.png'/></svg>" +
                "</body></html>",
        "OEBPS/chapter2.xhtml" to
            "<html xmlns='http://www.w3.org/1999/xhtml'><head><title>第二章</title></head>" +
                "<body><h1>第二章 EPUB</h1><p>第二章正文</p></body></html>",
        "OEBPS/Images/pic one.png" to "png-one",
        "OEBPS/Images/中文图.png" to "png-two"
    )
}
