package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.MD5Utils
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.ArrayList
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt

class PdfFile(var book: Book) {

    var info: Map<String, @JvmSuppressWildcards Any>? = null

    var cover: InputStream? = null
    private var coverBytes: ByteArray? = null
    private var infoLoaded = false

    private fun parseBookInfo(): Pair<Map<String, @JvmSuppressWildcards Any>?, InputStream?> {
        if (!infoLoaded) {
            PDDocument.load(book.getLocalFile()).use { document ->
                val metadata = LinkedHashMap<String, Any>()
                val documentInfo = document.documentInformation
                putIfNotBlank(metadata, "Title", documentInfo.title)
                putIfNotBlank(metadata, "Author", documentInfo.author)
                putIfNotBlank(metadata, "Subject", documentInfo.subject)
                putIfNotBlank(metadata, "Keywords", documentInfo.keywords)
                putIfNotBlank(metadata, "Creator", documentInfo.creator)
                putIfNotBlank(metadata, "Producer", documentInfo.producer)
                documentInfo.creationDate?.time?.let { metadata["CreationDate"] = it.toString() }
                documentInfo.modificationDate?.time?.let { metadata["ModificationDate"] = it.toString() }
                metadata["PageCount"] = document.numberOfPages
                info = metadata
                infoLoaded = true
            }
        }
        cover = coverBytes?.let(::ByteArrayInputStream)
        return Pair(info, cover)
    }

    private fun upBookInfo() {
        parseBookInfo().first?.let { metadata ->
            val title = metadata["Title"] as? String
            if (!title.isNullOrBlank()) {
                book.name = title
            } else if (book.name.isBlank()) {
                book.name = fallbackTitle()
            }
            (metadata["Author"] as? String)?.takeIf { it.isNotBlank() }?.let {
                book.author = it
            }
            (metadata["Subject"] as? String)?.takeIf { it.isNotBlank() }?.let {
                book.intro = it
            }
        }
        updateCover()
    }

    private fun updateCover() {
        val coverFile = MD5Utils.md5Encode16(book.bookUrl) + ".jpg"
        val relativeCoverUrl = Paths.get("assets", book.getUserNameSpace(), "covers", coverFile)
            .toString()
            .replace("\\", "/")
        book.coverUrl = "/$relativeCoverUrl"
        val target = Paths.get(book.workRoot(), "storage", relativeCoverUrl).toFile()
        if (target.isFile && target.length() > 0L) return
        val bytes = coverBytes ?: renderCover()?.also {
            coverBytes = it
            cover = ByteArrayInputStream(it)
        } ?: return
        writeCoverAtomically(target, bytes)
    }

    private fun getContent(chapter: BookChapter): String? {
        PDDocument.load(book.getLocalFile()).use { document ->
            val pageCount = document.numberOfPages
            if (pageCount <= 0) return ""
            val fallbackPage = chapter.url.substringAfterLast('-', "")
                .toIntOrNull()
                ?: chapter.index
            val start = (chapter.start ?: fallbackPage.toLong())
                .toInt()
                .coerceIn(0, pageCount - 1)
            val end = (chapter.end ?: fallbackPage.toLong())
                .toInt()
                .coerceIn(start, pageCount - 1)
            val stripper = PDFTextStripper().apply {
                sortByPosition = true
                startPage = start + 1
                endPage = end + 1
            }
            return stripper.getText(document).trim()
        }
    }

    private fun renderCover(): ByteArray? {
        PDDocument.load(book.getLocalFile()).use { document ->
            if (document.numberOfPages <= 0) return null
            val page = document.getPage(0)
            val dimensions = displaySize(page) ?: return null
            val targetWidth = normalizedCoverWidth(book.getPdfImageWidth())
            val targetHeight = (targetWidth * dimensions[1] / dimensions[0])
                .roundToInt()
                .coerceIn(1, 8192)
            val dpi = 72f * targetWidth / dimensions[0].toFloat()
            val rendered = PDFRenderer(document).renderImageWithDPI(0, dpi, ImageType.RGB)
            val finalImage = BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB)
            try {
                val graphics = finalImage.createGraphics()
                try {
                    graphics.color = Color.WHITE
                    graphics.fillRect(0, 0, targetWidth, targetHeight)
                    graphics.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC
                    )
                    graphics.drawImage(rendered, 0, 0, targetWidth, targetHeight, null)
                } finally {
                    graphics.dispose()
                }
                val output = ByteArrayOutputStream()
                if (!ImageIO.write(finalImage, "jpg", output)) return null
                return output.toByteArray()
            } finally {
                rendered.flush()
                finalImage.flush()
            }
        }
    }

    private fun writeCoverAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (!parent.exists() && !parent.mkdirs()) {
            throw java.io.IOException("PDF 封面缓存目录创建失败")
        }
        val temp = Files.createTempFile(parent.toPath(), ".pdf-cover-", ".jpg")
        try {
            Files.write(temp, bytes)
            try {
                Files.move(
                    temp,
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun displaySize(page: PDPage): DoubleArray? {
        val box = page.cropBox?.takeIf { it.width > 0f && it.height > 0f } ?: page.mediaBox
        val width = abs(box.width.toDouble())
        val height = abs(box.height.toDouble())
        if (!width.isFinite() || !height.isFinite() || width <= 0.0 || height <= 0.0) return null
        val rotation = ((page.rotation % 360) + 360) % 360
        return if (rotation == 90 || rotation == 270) {
            doubleArrayOf(height, width)
        } else {
            doubleArrayOf(width, height)
        }
    }

    private fun normalizedCoverWidth(value: Float): Int {
        if (!value.isFinite() || value < 80f || value > 2400f) return 800
        return value.roundToInt()
    }

    private fun fallbackTitle(): String {
        return book.originName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.')
            .ifBlank { book.name }
    }

    private fun putIfNotBlank(
        target: MutableMap<String, Any>,
        key: String,
        value: String?
    ) {
        value?.trim()?.takeIf { it.isNotEmpty() }?.let { target[key] = it }
    }

    private fun getChapterList(): ArrayList<BookChapter> {
        if (book.tocUrl.isEmpty()) {
            book.tocUrl = "page"
        }
        return if (book.tocUrl == "page") {
            getChapterListByPage()
        } else {
            getChapterListByOutline()
        }
    }

    private fun getChapterListByPage(): ArrayList<BookChapter> {
        val chapterList = ArrayList<BookChapter>()
        PDDocument.load(book.getLocalFile()).use { document ->
            for (pageIndex in 0 until document.numberOfPages) {
                val name = "output-$pageIndex.png"
                val chapter = BookChapter()
                chapter.title = name
                chapter.index = pageIndex
                chapter.bookUrl = book.bookUrl
                chapter.url = name
                chapter.start = pageIndex.toLong()
                chapter.end = pageIndex.toLong()
                chapterList.add(chapter)
            }
        }
        book.latestChapterTitle = chapterList.lastOrNull()?.title
        book.totalChapterNum = chapterList.size
        return chapterList
    }

    private fun getChapterListByOutline(): ArrayList<BookChapter> {
        val chapterList = ArrayList<BookChapter>()
        PDDocument.load(book.getLocalFile()).use { document ->
            val pageCount = document.numberOfPages
            if (pageCount <= 0) return@use
            val outline: PDDocumentOutline? = document.documentCatalog.documentOutline
            if (outline == null) return@use

            val entries = ArrayList<Pair<Int, String>>()
            collectOutlineEntries(document, outline, entries)
            if (entries.isEmpty()) return@use

            /* 目录区间与 /getBookContent 的 start..end 闭区间一致。 */
            val uniqueEntries = entries
                .sortedBy { it.first }
                .distinctBy { it.first }
            val firstPage = uniqueEntries.first().first
            if (firstPage > 0) {
                addOutlineChapter(chapterList, "首章", 0, firstPage - 1)
            }
            for (i in uniqueEntries.indices) {
                val (start, title) = uniqueEntries[i]
                val end = if (i + 1 < uniqueEntries.size) {
                    uniqueEntries[i + 1].first - 1
                } else {
                    pageCount - 1
                }
                if (start <= end) {
                    addOutlineChapter(chapterList, title, start, end)
                }
            }
        }
        book.latestChapterTitle = chapterList.lastOrNull()?.title
        book.totalChapterNum = chapterList.size
        return chapterList
    }

    private fun collectOutlineEntries(
        document: PDDocument,
        node: PDOutlineNode,
        entries: ArrayList<Pair<Int, String>>
    ) {
        var current: PDOutlineItem? = node.firstChild
        while (current != null) {
            val page: PDPage? = runCatching { current.findDestinationPage(document) }.getOrNull()
            val pageIndex = if (page == null) {
                -1
            } else {
                document.documentCatalog.pages.indexOf(page)
            }
            if (pageIndex in 0 until document.numberOfPages) {
                val title = current.title?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "第 ${pageIndex + 1} 页"
                entries.add(pageIndex to title)
            }
            if (current.hasChildren()) {
                collectOutlineEntries(document, current, entries)
            }
            current = current.nextSibling
        }
    }

    private fun addOutlineChapter(
        chapterList: ArrayList<BookChapter>,
        title: String,
        start: Int,
        end: Int
    ) {
        val chapter = BookChapter()
        chapter.title = title
        chapter.index = chapterList.size
        chapter.bookUrl = book.bookUrl
        chapter.url = "chapter-${chapterList.size}"
        chapter.start = start.toLong()
        chapter.end = end.toLong()
        chapterList.add(chapter)
    }

    companion object {

        private val fileCache = LocalBookInstanceCache<PdfFile>()

        private fun getPdfFile(book: Book): PdfFile {
            return fileCache.get(book) { PdfFile(it) }
        }

        private inline fun <T> withFile(book: Book, block: (PdfFile) -> T): T {
            val pdfFile = getPdfFile(book)
            return synchronized(pdfFile) {
                pdfFile.book = book
                block(pdfFile)
            }
        }

        fun getChapterList(book: Book): ArrayList<BookChapter> {
            return withFile(book) { it.getChapterList() }
        }

        fun getContent(book: Book, chapter: BookChapter): String? {
            return withFile(book) { it.getContent(chapter) }
        }

        fun upBookInfo(book: Book, onlyCover: Boolean = false) {
            withFile(book) { pdfFile ->
                if (onlyCover) {
                    pdfFile.updateCover()
                } else {
                    pdfFile.upBookInfo()
                }
            }
        }

        internal fun clearCacheForTests() {
            fileCache.clear()
        }

        internal fun cachedInstanceCountForTests(): Int = fileCache.size()

        internal fun cachedInfoForTests(book: Book): Map<String, @JvmSuppressWildcards Any>? {
            return withFile(book) { it.info }
        }
    }
}
