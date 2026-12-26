package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.XmlUtils
import io.legado.app.utils.ZipUtils
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Paths
import java.util.ArrayList
import java.util.zip.ZipEntry
import java.util.Locale
import java.util.zip.ZipFile

class CbzFile(var book: Book) {

    var info: Map<String, @JvmSuppressWildcards Any>? = null

    var cover: InputStream? = null
    private var coverBytes: ByteArray? = null
    private var parsed = false

    private fun parseBookInfo(): Pair<Map<String, @JvmSuppressWildcards Any>?, InputStream?> {
        if (!parsed) {
            val localFile = book.getLocalFile()
            ZipUtils.validateArchive(localFile)
            ZipFile(localFile).use { zf ->
                val entries = zf.entries()
                val imageExt = listOf("jpg", "jpeg", "gif", "png", "bmp", "webp", "svg")
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement() as ZipEntry
                    if (!ZipUtils.isSafeEntryName(entry.name)) {
                        throw IOException("Unsafe CBZ entry: ${entry.name}")
                    }
                    if (!entry.isDirectory) {
                        val name = entry.name
                        if (name.equals("ComicInfo.xml") && info == null) {
                            zf.getInputStream(entry).use { inputStream ->
                                info = XmlUtils.xml2map(inputStream)
                            }
                        } else if (coverBytes == null) {
                            val ext = FileUtils.getFileExtetion(name).toLowerCase(Locale.ROOT)
                            if (imageExt.contains(ext)) {
                                coverBytes = ZipUtils.readEntryBytes(zf, entry)
                            }
                        }
                    }
                    if (info != null && coverBytes != null) break
                }
            }
            parsed = true
        }
        cover = coverBytes?.let { ByteArrayInputStream(it) }
        return Pair(info, cover)
    }

    private fun upBookInfo() {
        val result = parseBookInfo()
        if (result.first != null) {
            val bookInfo = result.first as Map<String, Any>
            val info = bookInfo["ComicInfo"] as Map<*, *>?
            book.name = info?.get("Title") as String? ?: book.name
            book.author = info?.get("Writer") as String? ?: book.author
        }
        updateCover()
    }

    private fun updateCover() {
        val coverFile = MD5Utils.md5Encode16(book.bookUrl) + ".jpg"
        val relativeCoverUrl = Paths.get("assets", book.getUserNameSpace(), "covers", coverFile).toString()
        book.coverUrl = "/" + relativeCoverUrl.replace("\\", "/")
        val coverUrl = Paths.get(book.workRoot(), "storage", relativeCoverUrl).toString()
        if (!File(coverUrl).exists()) {
            parseBookInfo()
            val bytes = coverBytes
            if (bytes != null) {
                FileUtils.writeInputStream(coverUrl, ByteArrayInputStream(bytes))
            }
        }
    }

    private fun getContent(chapter: BookChapter): String? {
        val normalized = chapter.url.replace('\\', '/')
        if (!ZipUtils.isSafeEntryName(normalized)) return ""
        val encodedHref = normalized.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }
        val alt = escapeHtml((book.name + " " + chapter.title).trim())
        return "<img src=\"$encodedHref\" alt=\"$alt\" />"
    }

    private fun escapeHtml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun getChapterList(): ArrayList<BookChapter> {
        val chapterList = ArrayList<BookChapter>()
        val imageFileList = ArrayList<String>()
        val localFile = book.getLocalFile()
        ZipUtils.validateArchive(localFile)
        ZipFile(localFile).use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement() as ZipEntry
                if (!ZipUtils.isSafeEntryName(entry.name)) {
                    throw IOException("Unsafe CBZ entry: ${entry.name}")
                }
                if (!entry.isDirectory) {
                    val name = entry.name
                    if (!name.endsWith(".xml")) {
                        imageFileList.add(name)
                    }
                }
            }
        }
        imageFileList.sort()
        for (i in 0 until imageFileList.size) {
            val name = imageFileList.get(i)
            val normalizedName = name.replace('\\', '/')
            val chapter = BookChapter()
            chapter.title = normalizedName
            chapter.index = i
            chapter.bookUrl = book.bookUrl
            chapter.url = normalizedName
            chapterList.add(chapter)
        }
        book.latestChapterTitle = chapterList.lastOrNull()?.title
        book.totalChapterNum = chapterList.size
        return chapterList
    }

    companion object {

        private val fileCache = LocalBookInstanceCache<CbzFile>()

        private fun getCbzFile(book: Book): CbzFile {
            return fileCache.get(book) { CbzFile(it) }
        }

        private inline fun <T> withFile(book: Book, block: (CbzFile) -> T): T {
            val cbzFile = getCbzFile(book)
            return synchronized(cbzFile) {
                cbzFile.book = book
                block(cbzFile)
            }
        }

        fun getChapterList(book: Book): ArrayList<BookChapter> {
            return withFile(book) { it.getChapterList() }
        }

        fun getContent(book: Book, chapter: BookChapter): String? {
            return withFile(book) { it.getContent(chapter) }
        }

        fun upBookInfo(book: Book, onlyCover: Boolean = false) {
            withFile(book) { cbzFile ->
                if (onlyCover) {
                    cbzFile.updateCover()
                } else {
                    cbzFile.upBookInfo()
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
