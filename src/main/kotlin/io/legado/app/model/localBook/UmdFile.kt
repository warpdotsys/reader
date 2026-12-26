package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import me.ag2s.umdlib.domain.UmdBook
import me.ag2s.umdlib.umd.UmdReader
import mu.KLogger
import mu.KotlinLogging
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Paths
import java.util.ArrayList

private val logger: KLogger = KotlinLogging.logger { }

class UmdFile(var book: Book) {

    private var umdBook: UmdBook? = null
    private var loadError: Throwable? = null

    init {
        try {
            getUmdBook()
        } catch (e: Exception) {
            loadError = e
            logger.warn("UMD读取失败 {}：{}", book.bookUrl, e.toString())
        }
    }

    private fun getUmdBook(): UmdBook {
        umdBook?.let { return it }
        loadError?.let { throw it }
        return try {
            readUmd().also { umdBook = it }
        } catch (e: Exception) {
            loadError = e
            throw e
        }
    }

    private fun readUmd(): UmdBook {
        LocalBook.getBookInputStream(book).use { input ->
            return UmdReader().read(input) ?: throw IOException("UMD 解析失败")
        }
    }

    private fun upBookInfo() {
        val hd = getUmdBook().header
        book.name = hd.title
        book.author = hd.author
        book.kind = hd.bookType
        updateCover()
    }

    private fun updateCover() {
        val parsed = getUmdBook()
        val coverFile = MD5Utils.md5Encode16(book.bookUrl) + ".jpg"
        val relativeCoverUrl = Paths.get("assets", book.getUserNameSpace(), "covers", coverFile).toString()
        book.coverUrl = "/" + relativeCoverUrl.replace("\\", "/")
        val coverUrl = Paths.get(book.workRoot(), "storage", relativeCoverUrl).toString()
        if (!File(coverUrl).exists()) {
            parsed.cover?.coverData?.let {
                FileUtils.writeBytes(coverUrl, it)
            }
        }
    }

    private fun getContent(chapter: BookChapter): String? {
        val nativeIndex = chapter.url.toIntOrNull() ?: chapter.index
        val parsed = getUmdBook()
        if (nativeIndex < 0 || nativeIndex >= parsed.chapters.contentLengths.size) return null
        return parsed.chapters.getContentString(nativeIndex)
    }

    private fun getChapterList(): ArrayList<BookChapter> {
        val chapterList = ArrayList<BookChapter>()
        val parsed = getUmdBook()
        parsed.chapters.titles.forEachIndexed { index, _ ->
            val title = parsed.chapters.getTitle(index)
            val chapter = BookChapter()
            chapter.title = title
            chapter.index = index
            chapter.bookUrl = book.bookUrl
            chapter.url = index.toString()
            chapterList.add(chapter)
        }
        book.latestChapterTitle = chapterList.lastOrNull()?.title
        book.totalChapterNum = chapterList.size
        return chapterList
    }

    private fun getImage(href: String): InputStream? {
        return null
    }

    companion object {

        private val fileCache = LocalBookInstanceCache<UmdFile>()

        private fun getUFile(book: Book): UmdFile {
            return fileCache.get(book) { UmdFile(it) }
        }

        private inline fun <T> withFile(book: Book, block: (UmdFile) -> T): T {
            val umdFile = getUFile(book)
            return synchronized(umdFile) {
                umdFile.book = book
                block(umdFile)
            }
        }

        fun getChapterList(book: Book): ArrayList<BookChapter> {
            return withFile(book) { it.getChapterList() }
        }

        fun getContent(book: Book, chapter: BookChapter): String? {
            return withFile(book) { it.getContent(chapter) }
        }

        fun getImage(book: Book, href: String): InputStream? {
            return withFile(book) { it.getImage(href) }
        }

        fun upBookInfo(book: Book, onlyCover: Boolean = false) {
            withFile(book) {
                if (onlyCover) {
                    it.updateCover()
                } else {
                    it.upBookInfo()
                }
            }
        }

        internal fun clearCacheForTests() {
            fileCache.clear()
        }

        internal fun cachedInstanceCountForTests(): Int {
            return fileCache.size()
        }
    }
}
