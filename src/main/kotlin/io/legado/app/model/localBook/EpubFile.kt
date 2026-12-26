package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.FileUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.ZipUtils
import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.Resource
import me.ag2s.epublib.domain.SpineReference
import me.ag2s.epublib.domain.TOCReference
import me.ag2s.epublib.epub.EpubReader
import mu.KLogger
import mu.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.select.Elements
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.file.Paths
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.zip.ZipFile

private val logger: KLogger = KotlinLogging.logger { }

class EpubFile(var book: Book) {

    private var epubBook: EpubBook? = null
    private var loadError: Throwable? = null

    init {
        try {
            getEpubBook()
        } catch (e: Exception) {
            loadError = e
            logger.warn("EPUB读取失败 {}：{}", book.bookUrl, e.toString())
        }
    }

    private fun getEpubBook(): EpubBook? {
        epubBook?.let { return it }
        loadError?.let { throw it }
        return try {
            readEpub().also { epubBook = it }
        } catch (e: Exception) {
            loadError = e
            throw e
        }
    }

    private fun requireEpubBook(): EpubBook {
        return getEpubBook() ?: throw (loadError ?: IOException("EPUB 解析失败"))
    }

    private fun readEpub(): EpubBook {
        val file = book.getLocalFile()
        ZipUtils.validateEpubArchive(file)
        return ZipFile(file).use { zip ->
            EpubReader().readEpubLazy(zip, "utf-8")
        }
    }

    private fun getContent(chapter: BookChapter): String? {
        if (chapter.url.contains("titlepage.xhtml")) {
            return "<img src=\"cover.jpeg\" />"
        }
        val epubBook = requireEpubBook()
        val nextUrl = chapter.getVariable("nextUrl")
        val hasBoundaryMetadata = nextUrl != null
        val nextChapterFirstResourceHref = nextUrl.orEmpty().substringBeforeLast("#")
        val currentChapterFirstResourceHref = chapter.url.substringBeforeLast("#")
        val isLastChapter = hasBoundaryMetadata && nextChapterFirstResourceHref.isBlank()
        val startFragmentId = chapter.startFragmentId
        val endFragmentId = chapter.endFragmentId
        val includeNextChapterResource = !endFragmentId.isNullOrBlank()
        val elements = Elements()
        var findChapterFirstSource = false
        for (res in epubBook.contents) {
            if (!findChapterFirstSource) {
                if (currentChapterFirstResourceHref != res.href) continue
                findChapterFirstSource = true
                elements.add(getBody(res, startFragmentId, endFragmentId))
                if (!hasBoundaryMetadata) break
                if (!isLastChapter && res.href == nextChapterFirstResourceHref) break
                continue
            }
            if (nextChapterFirstResourceHref != res.href) {
                elements.add(getBody(res, null, null))
            } else {
                if (includeNextChapterResource) {
                    elements.add(getBody(res, null, endFragmentId))
                }
                break
            }
        }
        elements.select("title").remove()
        elements.select("[hidden]").remove()
        elements.select("[style]")
            .filter { element ->
                element.attr("style")
                    .filterNot { it.isWhitespace() }
                    .contains("display:none", ignoreCase = true)
            }
            .forEach { it.remove() }
        var keptCoverImages = 0
        elements.select("img").forEach { image ->
            val src = image.attr("src")
            if (src.equals("cover.jpeg", ignoreCase = true) ||
                src.endsWith("/cover.jpeg", ignoreCase = true)
            ) {
                if (keptCoverImages == 0) {
                    keptCoverImages++
                } else {
                    image.remove()
                }
            }
        }
        if (book.getDelTag(Book.rubyTag)) {
            removeRubyAnnotations(elements)
        }
        return HtmlFormatter.formatKeepImg(elements.outerHtml())
    }

    private fun getBody(res: Resource, startFragmentId: String?, endFragmentId: String?): Element {
        val body = Jsoup.parse(decodeResource(res)).body()
        body.select("script, style").remove()
        sliceBodyByFragments(body, startFragmentId, endFragmentId)
        if (book.getDelTag(Book.hTag)) {
            body.select("h1, h2, h3, h4, h5, h6").remove()
        }
        body.select("image").forEach { image ->
            val href = image.attr("xlink:href")
                .ifBlank { image.attr("href") }
                .trim()
            image.tagName("img", Parser.NamespaceHtml)
            image.removeAttr("xlink:href")
            image.removeAttr("href")
            image.attr("src", href)
        }
        body.select("img").forEach { image ->
            val rawHref = image.attr("src").trim()
            if (rawHref.isEmpty() || EpubResourcePath.isExternal(rawHref)) {
                return@forEach
            }
            val resource = findResource(rawHref, res.href)
            val normalized = resource?.href ?: EpubResourcePath.resolve(res.href, rawHref)
            if (!normalized.isNullOrEmpty()) {
                image.attr("src", normalized)
            }
        }
        return body
    }

    private fun decodeResource(resource: Resource): String {
        val bytes = resource.data ?: return ""
        if (bytes.isEmpty()) return ""
        val charset = detectCharset(bytes)
        return String(bytes, charset)
    }

    private fun detectCharset(bytes: ByteArray): Charset {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) return Charsets.UTF_8
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return Charsets.UTF_16LE
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return Charsets.UTF_16BE
        }
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
        val declared = Regex(
            """<\?xml[^>]*\bencoding\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(head)?.groupValues?.getOrNull(1)
            ?: Regex(
                """<meta[^>]+charset\s*=\s*["']?([^"'\s/>;]+)""",
                RegexOption.IGNORE_CASE
            ).find(head)?.groupValues?.getOrNull(1)
        if (!declared.isNullOrBlank()) {
            val charset = runCatching { Charset.forName(declared.trim()) }.getOrNull()
            if (charset != null) return charset
        }
        val detected = runCatching { EncodingDetect.getHtmlEncode(bytes) }.getOrNull()
        if (!detected.isNullOrBlank()) {
            val charset = runCatching { Charset.forName(detected.trim()) }.getOrNull()
            if (charset != null) return charset
        }
        return Charsets.UTF_8
    }

    /**
     * 按 EPUB 的 fragment 锚点截取正文，保留锚点元素的祖先包装和子节点，
     * 避免字符串截断在嵌套结构或重复标签上误切。
     */
    private fun sliceBodyByFragments(
        body: Element,
        startFragmentId: String?,
        endFragmentId: String?
    ) {
        val startId = startFragmentId?.takeIf { it.isNotBlank() }
        val endId = endFragmentId?.takeIf { it.isNotBlank() && it != startId }
        val startElement = startId?.let { body.getElementById(it) }
        val endElement = endId?.let { body.getElementById(it) }
        if (startElement == null && endElement == null) return
        val order = body.getAllElements()
        if (startElement != null) {
            val startIndex = order.indexOf(startElement)
            trimBeforeElement(body, startElement)
            if (endElement != null) {
                val endIndex = order.indexOf(endElement)
                if (endIndex > startIndex && endElement.parent() != null) {
                    trimFromElement(body, endElement)
                }
            }
        } else if (endElement != null) {
            trimFromElement(body, endElement)
        }
    }

    private fun trimBeforeElement(body: Element, startElement: Element) {
        var current: Node? = startElement
        while (current != null && current !== body) {
            var previous = current.previousSibling()
            while (previous != null) {
                val nextPrevious = previous.previousSibling()
                previous.remove()
                previous = nextPrevious
            }
            current = current.parent()
        }
    }

    private fun trimFromElement(body: Element, endElement: Element) {
        if (endElement === body) {
            body.empty()
            return
        }
        val parent = endElement.parent() as? Element ?: return
        var node: Node? = endElement
        while (node != null) {
            val next = node.nextSibling()
            node.remove()
            node = next
        }
        var ancestor: Element? = parent
        while (ancestor != null && ancestor !== body) {
            var following = ancestor.nextSibling()
            while (following != null) {
                val nextFollowing = following.nextSibling()
                following.remove()
                following = nextFollowing
            }
            ancestor = ancestor.parent() as? Element
        }
    }

    private fun removeRubyAnnotations(elements: Elements) {
        elements.select("ruby").forEach { ruby ->
            ruby.select("rp, rt").remove()
            val textNode = TextNode(ruby.text())
            ruby.replaceWith(textNode)
            val previous = textNode.previousSibling()
            val next = textNode.nextSibling()
            when {
                previous is TextNode && next is TextNode -> {
                    previous.text(previous.text() + textNode.text() + next.text())
                    textNode.remove()
                    next.remove()
                }
                previous is TextNode -> {
                    previous.text(previous.text() + textNode.text())
                    textNode.remove()
                }
                next is TextNode -> {
                    textNode.text(textNode.text() + next.text())
                    next.remove()
                }
            }
        }
    }

    private fun getImage(href: String): InputStream? {
        return try {
            val normalized = EpubResourcePath.normalizePath(href)
            if (normalized != null &&
                (normalized.equals("cover.jpeg", ignoreCase = true) ||
                    normalized.endsWith("/cover.jpeg", ignoreCase = true))
            ) {
                return getEpubBook()?.coverImage?.data?.let(::ByteArrayInputStream)
            }
            val resource = findResource(href)
            resource?.data?.let(::ByteArrayInputStream)
        } catch (e: Exception) {
            null
        }
    }

    private fun findResource(href: String, baseHref: String? = null): Resource? {
        val resources = getEpubBook()?.resources ?: return null
        val lookupPaths = EpubResourcePath.lookupPaths(href, baseHref)
        for (path in lookupPaths) {
            resources.getByHref(path)?.let { return it }
        }
        val targets = lookupPaths.mapNotNull(EpubResourcePath::normalizePath).toSet()
        if (targets.isEmpty()) return null
        for (target in targets) {
            val matches = resources.getAllHrefs().filter { candidate ->
                val normalized = EpubResourcePath.normalizePath(candidate) ?: return@filter false
                normalized == target || normalized.endsWith("/$target")
            }
            if (matches.size == 1) {
                resources.getByHref(matches[0])?.let { return it }
            }
        }
        return null
    }

    private fun upBookInfo() {
        val loaded = try {
            getEpubBook()
        } catch (e: Exception) {
            null
        }
        if (loaded == null) {
            book.intro = "书籍导入异常"
        } else {
            val metadata = loaded.metadata
            book.name = metadata.firstTitle
            if (book.name.isEmpty()) {
                book.name = book.originName.replace(".epub", "")
            }
            if (metadata.authors.size > 0) {
                book.author = metadata.authors[0].toString().replace(Regex("^, |, $"), "")
            }
            if (metadata.descriptions.size > 0) {
                book.intro = Jsoup.parse(metadata.descriptions[0]).text()
            }
            updateCover()
        }
    }

    fun updateCover() {
        val coverFile = MD5Utils.md5Encode16(book.bookUrl) + ".jpg"
        val relativeCoverUrl = Paths.get("assets", book.getUserNameSpace(), "covers", coverFile).toString()
        val coverUrl = Paths.get(book.workRoot(), "storage", relativeCoverUrl).toString()
        val destination = File(coverUrl)
        if (!destination.isFile || destination.length() == 0L) {
            val coverData = try {
                getEpubBook()?.coverImage?.data
            } catch (e: Exception) {
                null
            }
            if (coverData == null || coverData.isEmpty()) {
                /* 没有内嵌封面时让前端使用生成封面，避免持久化一个必然 404 的 URL。 */
                book.coverUrl = null
                return
            }
            FileUtils.writeBytes(coverUrl, coverData)
        }
        if (destination.isFile && destination.length() > 0L) {
            book.coverUrl = "/" + relativeCoverUrl.replace("\\", "/")
        } else {
            book.coverUrl = null
        }
    }

    fun getChapterListBySpine(): ArrayList<BookChapter> {
        val chapterList = ArrayList<BookChapter>()
        requireEpubBook().spine?.spineReferences?.forEachIndexed { index, spinReference ->
            val spinResource = spinReference ?: return@forEachIndexed
            val resource = spinResource.resource
            if (resource == null) return@forEachIndexed
            val title = readResourceTitle(resource)
                ?: resource.title?.takeIf { it.isNotBlank() }
            val chapter = BookChapter()
            chapter.index = index
            chapter.bookUrl = book.bookUrl
            chapter.url = resource.href
            chapter.startFragmentId = resource.href
                .substringAfter("#", "")
                .takeIf { it.isNotBlank() }
            if (index == 0 && title.isNullOrEmpty()) {
                chapter.title = "封面"
            } else {
                chapter.title = title ?: ""
            }
            chapterList.add(chapter)
        }
        applyChapterBoundaries(chapterList)
        book.latestChapterTitle = chapterList.lastOrNull()?.title
        book.totalChapterNum = chapterList.size
        return chapterList
    }

    fun getChapterList(): ArrayList<BookChapter> {
        val chapterList = ArrayList<BookChapter>()
        collectTocChapters(requireEpubBook().tableOfContents?.tocReferences, chapterList)
        if (chapterList.isEmpty()) {
            return getChapterListBySpine()
        }
        applyChapterBoundaries(chapterList)
        book.latestChapterTitle = chapterList.lastOrNull()?.title
        book.totalChapterNum = chapterList.size
        return chapterList
    }

    private fun readResourceTitle(resource: Resource?): String? {
        if (resource == null) return null
        return try {
            Jsoup.parse(decodeResource(resource))
                .getElementsByTag("title")
                .firstOrNull()
                ?.text()
                ?.takeIf { it.isNotBlank() }
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }

    private fun collectTocChapters(
        references: List<TOCReference>?,
        chapterList: MutableList<BookChapter>
    ) {
        if (references.isNullOrEmpty()) return
        for (reference in references) {
            if (reference == null) continue
            val resource = reference.resource
            if (resource != null) {
                val fragmentId = reference.fragmentId?.takeIf { it.isNotBlank() }
                val chapter = BookChapter()
                chapter.bookUrl = book.bookUrl
                chapter.url = reference.completeHref
                chapter.startFragmentId = fragmentId
                val title = reference.title?.takeIf { it.isNotBlank() }
                    ?: resource.title?.takeIf { it.isNotBlank() }
                    ?: readResourceTitle(resource)
                chapter.title = title ?: if (chapterList.isEmpty()) "封面" else ""
                if (!reference.children.isNullOrEmpty()) {
                    chapter.isVolume = true
                }
                chapterList.add(chapter)
            }
            if (!reference.children.isNullOrEmpty()) {
                collectTocChapters(reference.children, chapterList)
            }
        }
    }

    private fun applyChapterBoundaries(chapterList: MutableList<BookChapter>) {
        for (index in chapterList.indices) {
            val chapter = chapterList[index]
            val nextChapter = chapterList.getOrNull(index + 1)
            chapter.index = index
            chapter.endFragmentId = nextChapter?.startFragmentId
            chapter.putVariable("nextUrl", nextChapter?.url ?: "")
        }
    }

    fun getChapterListBySpinAndToc(useTocTitle: Boolean = false): ArrayList<BookChapter> {
        val tocChapterList = getChapterList()
        val spinChapterList = getChapterListBySpine()
        if (spinChapterList.size == 0) {
            return tocChapterList
        }
        if (tocChapterList.size == 0) {
            return spinChapterList
        }
        val tocByUrl = tocChapterList.associateBy { it.url }
        val tocCountByBase = tocChapterList.groupingBy { it.url.substringBeforeLast("#") }.eachCount()
        val uniqueTocByBase = tocChapterList
            .filter { tocCountByBase[it.url.substringBeforeLast("#")] == 1 }
            .associateBy { it.url.substringBeforeLast("#") }
        for (chapter in spinChapterList) {
            val baseUrl = chapter.url.substringBeforeLast("#")
            val tocChapter = tocByUrl[chapter.url]
                ?: uniqueTocByBase[baseUrl]
                ?: continue
            if (tocChapter.title.isEmpty()) continue
            if (!useTocTitle && chapter.title.isNotEmpty()) continue
            chapter.title = tocChapter.title
        }
        applyChapterBoundaries(spinChapterList)
        book.latestChapterTitle = spinChapterList.lastOrNull()?.title
        book.totalChapterNum = spinChapterList.size
        return spinChapterList
    }

    fun getChapterListByTocAndSpin(useSpinTitle: Boolean = false): ArrayList<BookChapter> {
        val tocChapterList = getChapterList()
        val spinChapterList = getChapterListBySpine()
        if (tocChapterList.size == 0) {
            return spinChapterList
        }
        if (spinChapterList.size == 0) {
            return tocChapterList
        }
        val spinByUrl = spinChapterList.associateBy { it.url }
        val tocCountByBase = tocChapterList.groupingBy { it.url.substringBeforeLast("#") }.eachCount()
        for (chapter in tocChapterList) {
            val baseUrl = chapter.url.substringBeforeLast("#")
            val spinChapter = spinByUrl[chapter.url]
                ?: (if (tocCountByBase[baseUrl] == 1) spinByUrl[baseUrl] else null)
                ?: continue
            if (spinChapter.title.isEmpty()) continue
            if (!useSpinTitle && chapter.title.isNotEmpty()) continue
            chapter.title = spinChapter.title
        }
        applyChapterBoundaries(tocChapterList)
        book.latestChapterTitle = tocChapterList.lastOrNull()?.title
        book.totalChapterNum = tocChapterList.size
        return tocChapterList
    }

    companion object {

        private val fileCache = LocalBookInstanceCache<EpubFile>()

        private fun getEFile(book: Book): EpubFile {
            return fileCache.get(book) { EpubFile(it) }
        }

        private inline fun <T> withFile(book: Book, block: (EpubFile) -> T): T {
            val epubFile = getEFile(book)
            return synchronized(epubFile) {
                epubFile.book = book
                block(epubFile)
            }
        }

        fun getChapterList(book: Book): ArrayList<BookChapter> {
            return withFile(book) { epubFile ->
                if (book.tocUrl.isEmpty()) {
                    book.tocUrl = "spin+toc"
                }
                when (book.tocUrl) {
                    "toc" -> {
                        logger.info("epubFile.getChapterList")
                        epubFile.getChapterList()
                    }
                    "spin" -> {
                        logger.info("epubFile.getChapterListBySpine")
                        epubFile.getChapterListBySpine()
                    }
                    "spin<toc" -> {
                        logger.info("epubFile.getChapterListBySpinAndToc true")
                        epubFile.getChapterListBySpinAndToc(true)
                    }
                    "spin+toc" -> {
                        logger.info("epubFile.getChapterListBySpinAndToc")
                        epubFile.getChapterListBySpinAndToc()
                    }
                    "toc+spin" -> {
                        logger.info("epubFile.getChapterListByTocAndSpin")
                        epubFile.getChapterListByTocAndSpin()
                    }
                    "toc<spin" -> {
                        logger.info("epubFile.getChapterListByTocAndSpin true")
                        epubFile.getChapterListByTocAndSpin(true)
                    }
                    else -> {
                        logger.info("epubFile.getChapterListBySpinAndToc")
                        epubFile.getChapterListBySpinAndToc()
                    }
                }
            }
        }

        fun getContent(book: Book, chapter: BookChapter): String? {
            return withFile(book) { it.getContent(chapter) }
        }

        fun getImage(book: Book, href: String): InputStream? {
            return withFile(book) { it.getImage(href) }
        }

        fun upBookInfo(book: Book, onlyCover: Boolean = false) {
            withFile(book) { epubFile ->
                if (onlyCover) {
                    epubFile.updateCover()
                } else {
                    epubFile.upBookInfo()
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
