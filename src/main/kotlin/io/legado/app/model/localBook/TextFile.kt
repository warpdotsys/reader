package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.help.DefaultData
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.StringUtils
import mu.KLogger
import mu.KotlinLogging
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.ArrayList
import java.util.regex.Pattern
import kotlin.text.toPattern
import kotlin.math.min

private val logger: KLogger = KotlinLogging.logger { }

class TextFile(private val book: Book) {

    private val blank: Byte = '\n'.toByte()

    private val bufferSize = 512000

    private val maxLengthWithNoToc = 10240

    private val maxLengthWithToc = 102400

    private var charset: Charset = book.fileCharset()

    private fun bomLength(bytes: ByteArray, length: Int = bytes.size): Int {
        if (length >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) return 3
        if (length >= 2 &&
            ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        ) return 2
        return 0
    }

    private fun skipBom(input: InputStream): Long {
        if (!input.markSupported()) return 0L
        input.mark(4)
        val prefix = ByteArray(3)
        val read = input.read(prefix)
        val length = bomLength(prefix, read.coerceAtLeast(0))
        input.reset()
        if (length > 0) {
            input.skip(length.toLong())
        }
        return length.toLong()
    }

    @Throws(FileNotFoundException::class)
    fun getChapterList(): ArrayList<BookChapter> {
        if (book.charset == null || book.tocUrl.isBlank()) {
            LocalBook.getBookInputStream(book).use { bis ->
                val buffer = ByteArray(bufferSize)
                val length = bis.read(buffer)
                if (book.charset.isNullOrBlank()) {
                    book.charset = EncodingDetect.getEncode(buffer.copyOf(length))
                }
                charset = book.fileCharset()
                if (book.tocUrl.isBlank()) {
                    val contentStart = bomLength(buffer, length)
                    val blockContent = String(buffer, contentStart, length - contentStart, charset)
                    book.tocUrl = getTocRule(blockContent)?.pattern() ?: ""
                }
            }
        }
        val toc = analyze(book.tocUrl.toPattern(Pattern.MULTILINE))
        toc.forEachIndexed { index, bookChapter ->
            bookChapter.index = index
            bookChapter.bookUrl = book.bookUrl
            bookChapter.url = MD5Utils.md5Encode16(book.originName + index + bookChapter.title)
        }
        book.latestChapterTitle = toc.last().title
        book.totalChapterNum = toc.size
        return toc
    }

    private fun analyze(pattern: Pattern?): ArrayList<BookChapter> {
        if (pattern?.pattern().isNullOrEmpty()) {
            return analyze()
        }
        val pat = pattern ?: return analyze()
        val toc = ArrayList<BookChapter>()
        LocalBook.getBookInputStream(book).buffered().use { bis ->
            var blockContent: String? = null
            var curOffset = skipBom(bis)
            var length = 0
            val buffer = ByteArray(bufferSize)
            var bufferStart = 0
            while (true) {
                val readSize = bis.read(buffer, bufferStart, bufferSize - bufferStart)
                length = readSize
                if (readSize <= 0) break
                var end = bufferStart + length
                if (end == bufferSize) {
                    for (i in bufferStart + length - 1 downTo 0) {
                        if (buffer[i] == blank) {
                            end = i
                            break
                        }
                    }
                }
                blockContent = String(buffer, 0, end, charset)
                buffer.copyInto(buffer, 0, end, bufferStart + length)
                bufferStart = bufferStart + length - end
                length = end
                var seekPos = 0
                val matcher = pat.matcher(blockContent)
                while (matcher.find()) {
                    val chapterStart = matcher.start()
                    val chapterContent = blockContent.substring(seekPos, chapterStart)
                    val chapterLength = chapterContent.toByteArray(charset).size
                    val lastChapter = toc.lastOrNull()
                    val lastStart = lastChapter?.start ?: curOffset
                    if (book.getSplitLongChapter() &&
                        curOffset + chapterLength - lastStart > maxLengthWithToc
                    ) {
                        lastChapter?.let {
                            it.end = it.start
                            it.isVolume = true
                            it.tag = null
                        }
                        val lastTitle = toc.lastOrNull()?.title
                        val lastTitleLength = lastTitle?.toByteArray(charset)?.size ?: 0
                        val chapters = analyze(
                            lastStart + lastTitleLength,
                            curOffset + chapterLength
                        )
                        if (lastTitle != null) {
                            chapters.forEachIndexed { index, bookChapter ->
                                bookChapter.title = "" + lastTitle + '(' + (index + 1) + ')'
                            }
                        }
                        toc.addAll(chapters)
                        val curChapter = BookChapter()
                        curChapter.title = matcher.group()
                        curChapter.start = curOffset + chapterLength
                        toc.add(curChapter)
                    } else if (seekPos == 0 && chapterStart != 0) {
                        if (toc.isEmpty()) {
                            val lastTitle = StringUtils.trim(chapterContent)
                            if (lastTitle.length > 0) {
                                val qyChapter = BookChapter()
                                qyChapter.title = "前言"
                                qyChapter.start = curOffset
                                qyChapter.end = curOffset + chapterLength.toLong()
                                toc.add(qyChapter)
                            }
                            val curChapter = BookChapter()
                            curChapter.title = matcher.group()
                            curChapter.start = curOffset + chapterLength.toLong()
                            toc.add(curChapter)
                        } else {
                            val lastChapter = toc.last()
                            lastChapter.isVolume = chapterContent.substringAfter(lastChapter.title).isBlank()
                            lastChapter.end = lastChapter.end!! + chapterLength
                            val curChapter = BookChapter()
                            curChapter.title = matcher.group()
                            curChapter.start = lastChapter.end
                            toc.add(curChapter)
                        }
                    } else {
                        if (toc.isNotEmpty()) {
                            val lastChapter = toc.last()
                            lastChapter.isVolume = chapterContent.substringAfter(lastChapter.title).isBlank()
                            lastChapter.end = lastChapter.start!! + chapterContent.toByteArray(charset).size
                            val curChapter = BookChapter()
                            curChapter.title = matcher.group()
                            curChapter.start = lastChapter.end
                            toc.add(curChapter)
                        } else {
                            val curChapter = BookChapter()
                            curChapter.title = matcher.group()
                            curChapter.start = curOffset
                            curChapter.end = curOffset
                            toc.add(curChapter)
                        }
                    }
                    seekPos += chapterContent.length
                }
                curOffset += length
                toc.lastOrNull()?.end = curOffset
            }
        }
        System.gc()
        System.runFinalization()
        return toc
    }

    private fun analyze(fileStart: Long = 0L, fileEnd: Long = Long.MAX_VALUE): ArrayList<BookChapter> {
        val toc: ArrayList<BookChapter>
        var blockPos = 0
        toc = ArrayList()
        LocalBook.getBookInputStream(book).buffered().use { bis ->
            var blockPos = 0
            var curOffset = if (fileStart == 0L) skipBom(bis) else 0L
            var chapterPos = 0
            var length = 0
            val buffer = ByteArray(bufferSize)
            var bufferStart = 0
            if (fileStart != 0L) {
                bis.skip(fileStart)
                curOffset = fileStart
            }
            while (fileEnd - curOffset - bufferStart > 0) {
                val readSize = bis.read(
                    buffer,
                    bufferStart,
                    min((bufferSize - bufferStart).toLong(), fileEnd - curOffset - bufferStart).toInt()
                )
                length = readSize
                if (readSize <= 0) break
                blockPos++
                var chapterOffset = 0
                length += bufferStart
                var strLength = length
                chapterPos = 0
                while (strLength > 0) {
                    chapterPos++
                    if (strLength > maxLengthWithNoToc) {
                        var end = length
                        var i = chapterOffset + maxLengthWithNoToc
                        if (i < length) {
                            while (i < length) {
                                if (buffer[i++] == blank) {
                                    end = i - 1
                                    break
                                }
                            }
                        }
                        val chapter = BookChapter()
                        chapter.title = "第${blockPos}章(${chapterPos})"
                        chapter.start = toc.lastOrNull()?.end ?: curOffset
                        chapter.end = chapter.start!! + end - chapterOffset
                        toc.add(chapter)
                        strLength -= end - chapterOffset
                        chapterOffset = end
                        continue
                    }
                    buffer.copyInto(buffer, 0, length - strLength, length)
                    length -= strLength
                    bufferStart = strLength
                    strLength = 0
                }
                curOffset += length
            }
            if (bufferStart > 100 || toc.isEmpty()) {
                val chapter = BookChapter()
                chapter.title = "第${blockPos}章(${chapterPos})"
                chapter.start = toc.lastOrNull()?.end ?: curOffset
                chapter.end = chapter.start!! + bufferStart
                toc.add(chapter)
            } else {
                toc.lastOrNull()?.end = toc.last().end!! + bufferStart
            }
        }
        return toc
    }

    private fun getTocRule(content: String): Pattern? {
        val rules = getTocRules().reversed()
        var maxCs = 1
        var tocPattern: Pattern? = null
        for (tocRule in rules) {
            val pattern = tocRule.rule.toPattern(Pattern.MULTILINE)
            val matcher = pattern.matcher(content)
            var cs = 0
            while (matcher.find()) {
                cs++
            }
            if (cs >= maxCs) {
                maxCs = cs
                tocPattern = pattern
            }
        }
        return tocPattern
    }

    private fun getTocRules(): List<TxtTocRule> {
        return DefaultData.txtTocRules.filter { it.enable }
    }

    companion object {

        @Throws(FileNotFoundException::class)
        fun getChapterList(book: Book): ArrayList<BookChapter> {
            return TextFile(book).getChapterList()
        }

        @Throws(FileNotFoundException::class)
        fun getContent(book: Book, bookChapter: BookChapter): String {
            val count = (bookChapter.end!! - bookChapter.start!!).toInt()
            val buffer = ByteArray(count)
            LocalBook.getBookInputStream(book).use { bis ->
                bis.skip(bookChapter.start!!)
                bis.read(buffer)
            }
            if (book.charset == null) {
                book.charset = EncodingDetect.getEncode(book.getLocalFile())
            }
            val raw = String(buffer, book.fileCharset())
            val withoutTitle = if (raw.startsWith(bookChapter.title)) {
                raw.removePrefix(bookChapter.title)
            } else {
                raw
            }
            val cleaned = withoutTitle.replace("^[\\n\\s]+".toRegex(), "　　")
            return if (cleaned.isBlank()) "" else cleaned
        }
    }
}
