package io.legado.app.help

import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.DataUriUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.getFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object BookHelp {

    private const val cacheImageFolderName = "images"
    private const val imageProbeBytes = 8192
    private val downloadImages = CopyOnWriteArraySet<String>()
    private val svgTagRegex = Regex("<svg(?:\\s|>)", RegexOption.IGNORE_CASE)

    val knownImageSuffixes: List<String> = listOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg",
        "ico", "tif", "tiff", "avif", "heic", "heif", "jp2", "jxl"
    )
    private val knownImageSuffixSet = knownImageSuffixes.toSet()

    /**
     * 按实际字节识别图片格式，避免无扩展名或 .php 等地址把 PNG/JPEG 写入错误后缀。
     */
    fun detectImageExtension(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) return "jpg"
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) return "png"
        if (bytes.startsWithAscii("GIF87a") || bytes.startsWithAscii("GIF89a")) return "gif"
        if (bytes.size >= 12 &&
            bytes.startsWithAscii("RIFF") &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) return "webp"
        if (bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) return "bmp"
        if (bytes.size >= 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            if ((b0 == 0x49 && b1 == 0x49 && b2 == 0x2A && b3 == 0x00) ||
                (b0 == 0x4D && b1 == 0x4D && b2 == 0x00 && b3 == 0x2A)
            ) return "tif"
            if (b0 == 0x00 && b1 == 0x00 && b2 == 0x01 && b3 == 0x00) return "ico"
        }
        if (bytes.size >= 12 && bytes.startsWithAsciiAt(4, "ftyp")) {
            val brand = String(bytes, 8, 4, Charsets.ISO_8859_1)
            if (brand == "avif" || brand == "avis") return "avif"
            if (brand in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1")) return "heic"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            bytes[2] == 0x00.toByte() && bytes[3] == 0x0C.toByte() &&
            bytes.startsWithAsciiAt(4, "jP  ")
        ) return "jp2"
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0x0A.toByte()
        ) return "jxl"

        val probeLength = minOf(bytes.size, imageProbeBytes)
        val headText = String(bytes, 0, probeLength, Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (!headText.startsWith("<")) return null
        return if (svgTagRegex.containsMatchIn(headText)) "svg" else null
    }

    fun imageMimeType(bytes: ByteArray): String? {
        return when (detectImageExtension(bytes)) {
            "jpg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "tif" -> "image/tiff"
            "avif" -> "image/avif"
            "heic" -> "image/heic"
            "jp2" -> "image/jp2"
            "jxl" -> "image/jxl"
            else -> null
        }
    }

    fun imageMimeType(file: File): String? {
        if (!file.isFile || file.length() <= 0L) return null
        return try {
            val probeLength = minOf(file.length(), imageProbeBytes.toLong()).toInt()
            val probe = ByteArray(probeLength)
            val count = file.inputStream().use { it.readNBytes(probe, 0, probeLength) }
            if (count <= 0) null else imageMimeType(if (count == probe.size) probe else probe.copyOf(count))
        } catch (_: Exception) {
            null
        }
    }

    fun imageExtension(bytes: ByteArray, fallback: String = "jpg"): String {
        detectImageExtension(bytes)?.let { return it }
        val normalized = fallback.trim().lowercase(Locale.ROOT)
        return if (normalized in knownImageSuffixSet) normalized else "jpg"
    }

    fun isImageBytes(bytes: ByteArray): Boolean = detectImageExtension(bytes) != null

    fun isImageFile(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return try {
            val probeLength = minOf(file.length(), imageProbeBytes.toLong()).toInt()
            val probe = ByteArray(probeLength)
            val count = file.inputStream().use { it.readNBytes(probe, 0, probeLength) }
            count > 0 && isImageBytes(if (count == probe.size) probe else probe.copyOf(count))
        } catch (_: Exception) {
            false
        }
    }

    private fun ByteArray.startsWithAscii(prefix: String): Boolean {
        return startsWithAsciiAt(0, prefix)
    }

    private fun ByteArray.startsWithAsciiAt(offset: Int, text: String): Boolean {
        if (offset < 0 || size - offset < text.length) return false
        for (i in text.indices) {
            if (this[offset + i] != text[i].code.toByte()) return false
        }
        return true
    }

    private fun formatFolderName(folderName: String): String {
        return folderName.replace(Regex("[\\\\/:*?\"<>|.]"), "")
    }

    fun formatAuthor(author: String?): String {
        return author
            ?.replace(Regex("作\\s*者[\\s:：]*"), "")
            ?.replace(Regex("\\s+"), " ")
            ?.trim { it <= ' ' } ?: ""
    }

    fun formatBookName(name: String): String {
        return name.replace(AppPattern.nameRegex, "").trim { it <= ' ' }
    }

    fun formatBookAuthor(author: String): String {
        return author.replace(AppPattern.authorRegex, "").trim { it <= ' ' }
    }

    fun getBookCacheDir(book: Book): File {
        val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
        val bookDir = book.getBookDir()
        if (bookDir.length == 0) {
            throw Exception("bookDir不能为空")
        }
        val localCacheDir = File(bookDir).getFile(md5Encode)
        if (!localCacheDir.exists()) {
            localCacheDir.mkdirs()
        }
        return localCacheDir
    }

    fun getContent(book: Book, bookChapter: BookChapter): String? {
        val file = getBookCacheDir(book)
        val file2 = file.getFile(String.format("%d.txt", bookChapter.index))
        if (file2.exists()) {
            return file2.readText()
        }
        if (book.isLocalBook()) {
            val content = LocalBook.getContent(book, bookChapter)
            if (content != null && book.isEpub()) {
                saveText(book, bookChapter, content)
            }
            return content
        }
        return null
    }

    /**
     * 目录规则或正文清理配置变化后，按章节 index 命名的旧正文缓存必须整体失效。
     */
    fun clearContentCache(book: Book) {
        try {
            val md5Encode = MD5Utils.md5Encode(book.bookUrl).toString()
            val bookDir = book.getBookDir()
            if (bookDir.isEmpty()) return
            val dir = File(bookDir).getFile(md5Encode)
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".txt", ignoreCase = true) &&
                    file.nameWithoutExtension.toIntOrNull() != null
                ) {
                    file.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    fun delContent(book: Book, bookChapter: BookChapter) {
        val file = getBookCacheDir(book)
        FileUtils.createFileIfNotExist(file, String.format("%d.txt", bookChapter.index)).delete()
    }

    suspend fun saveContent(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String
    ) {
        saveText(book, bookChapter, content)
        saveImages(scope, bookSource, book, bookChapter, content)
    }

    fun saveText(book: Book, bookChapter: BookChapter, content: String) {
        val file = getBookCacheDir(book)
        FileUtils.createFileIfNotExist(file, String.format("%d.txt", bookChapter.index)).writeText(content)
    }

    suspend fun saveImages(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        persistImage: ((File, ByteArray) -> Boolean)? = null
    ) {
        val awaitList = arrayListOf<Deferred<Int>>()
        content.split("\n").forEach {
            val matcher = AppPattern.imgPattern.matcher(it)
            while (matcher.find()) {
                matcher.group(1)?.let { src ->
                    val mSrc = if (DataUriUtils.isDataUri(src)) {
                        src
                    } else {
                        NetworkUtils.getAbsoluteURL(bookChapter.getAbsoluteURL(), src)
                    }
                    val req = scope.async {
                        saveImage(bookSource, book, mSrc, persistImage)
                        1
                    }
                    awaitList.add(req)
                }
            }
        }
        awaitList.forEach {
            it.await()
        }
    }

    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        persistImage: ((File, ByteArray) -> Boolean)? = null
    ) {
        while (true) {
            if (isImageFile(getImage(book, src))) {
                return
            }
            // add 才是原子的占位操作：单用 contains→add 会让同一 URL 的两个
            // 并发请求同时通过检查、重复下载并互相覆盖同一个缓存文件。
            if (downloadImages.add(src)) {
                // check→add 之间前一个下载者可能刚好完成并写入缓存；拿到占位后
                // 再查一次，避免后到者重新发起已经完成的下载。
                if (isImageFile(getImage(book, src))) {
                    downloadImages.remove(src)
                    return
                }
                break
            }
            delay(25)
        }
        val analyzeUrl = AnalyzeUrl(src, source = bookSource)
        try {
            val rawBytes = analyzeUrl.getByteArrayAwait()
            val bytes = ImageDecoder.decodeContent(src, rawBytes, bookSource, book)
            bytes?.takeIf { isImageBytes(it) }?.let {
                val suffix = imageExtension(it, getImageSuffix(src))
                val target = File(
                    File(getBookCacheDir(book), cacheImageFolderName),
                    MD5Utils.md5Encode16(src) + '.' + suffix
                )
                val saved = persistImage?.invoke(target, it) ?: run {
                    FileUtils.createFileIfNotExist(
                        getBookCacheDir(book),
                        cacheImageFolderName,
                        target.name
                    ).writeBytes(it)
                    true
                }
                if (!saved) return
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            downloadImages.remove(src)
        }
    }

    fun getImage(book: Book, src: String): File {
        val cacheDir = getBookCacheDir(book).getFile(cacheImageFolderName)
        val baseName = MD5Utils.md5Encode16(src)
        val preferredSuffix = getImageSuffix(src)
        val preferred = cacheDir.getFile("$baseName.$preferredSuffix")
        if (isImageFile(preferred)) return preferred
        for (suffix in knownImageSuffixes) {
            if (suffix == preferredSuffix) continue
            val candidate = cacheDir.getFile("$baseName.$suffix")
            if (isImageFile(candidate)) return candidate
        }
        return preferred
    }

    fun getImageSuffix(src: String): String {
        val path = src.trim()
            .substringBefore(',')
            .substringBefore('?')
            .substringBefore('#')
        val suffix = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (suffix in knownImageSuffixSet) suffix else "jpg"
    }
}
