package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.exception.ContentEmptyException
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * 正文解析。
 *
 * 先按正文规则取第一页；`nextContentUrl` 只给一个链接时串行翻页（遇到下一章地址就停），
 * 给出多个时用 [async] 并发抓取再按顺序拼接。最后套 `replaceRegex` 做一次替换。
 */
object BookContent {

    suspend fun analyzeContent(
        body: String?,
        book: Book,
        bookChapter: BookChapter,
        bookSource: BookSource,
        baseUrl: String,
        redirectUrl: String,
        nextChapterUrl: String? = null,
        debugLog: DebugLog? = null
    ): String {
        if (body == null) {
            throw Exception("error_get_web_content")
        }
        debugLog?.log(bookSource.bookSourceUrl, "≡获取成功:$baseUrl")
        val nextChapterAbsoluteUrl = nextChapterUrl
            ?.takeIf { it.isNotBlank() }
            ?.let { NetworkUtils.getAbsoluteURL(redirectUrl, it) }
        val content = StringBuilder()
        fun urlKey(value: String): String =
            NetworkUtils.getAbsoluteURLWithoutOptions(redirectUrl, value)

        val visitedUrls = linkedSetOf(urlKey(redirectUrl))
        val contentRule = bookSource.contentRule
        val analyzeRule = AnalyzeRule(book, bookSource, debugLog).setContent(body, baseUrl)
        analyzeRule.setCoroutineContext(coroutineContext)
        analyzeRule.setRedirectUrl(redirectUrl)
        analyzeRule.chapter = bookChapter
        analyzeRule.nextChapterUrl = nextChapterUrl
        coroutineContext.ensureActive()
        val firstPage = analyzeContent(
            book, baseUrl, redirectUrl, body, contentRule, bookChapter, bookSource,
            nextChapterUrl, debugLog = debugLog
        )
        content.append(firstPage.first)

        fun isNextChapter(candidateUrl: String?): Boolean {
            if (candidateUrl.isNullOrBlank() || nextChapterAbsoluteUrl == null) return false
            return urlKey(candidateUrl) == urlKey(nextChapterAbsoluteUrl)
        }

        val followUrls = firstPage.second.filterNot { url ->
            val key = urlKey(url)
            key.isBlank() ||
                key == urlKey(redirectUrl) ||
                (nextChapterAbsoluteUrl != null && key == urlKey(nextChapterAbsoluteUrl))
        }.distinctBy(::urlKey)
        if (followUrls.size == 1) {
            var nextUrl = followUrls[0]
            while (nextUrl.isNotEmpty() && visitedUrls.add(urlKey(nextUrl))) {
                if (isNextChapter(nextUrl)) break
                coroutineContext.ensureActive()
                val res = fetchPage(nextUrl, book, bookSource, debugLog) ?: break
                if (isNextChapter(res.getUrl())) break
                val nextBody = res.body
                if (nextBody == null) {
                    debugLog?.log(bookSource.bookSourceUrl, "◇正文分页响应为空:$nextUrl")
                    break
                }
                val nextPage = try {
                    analyzeContent(
                        book, nextUrl, res.getUrl(), nextBody, contentRule, bookChapter,
                        bookSource, nextChapterUrl, printLog = false, debugLog = debugLog
                    )
                } catch (e: Exception) {
                    coroutineContext.ensureActive()
                    debugLog?.log(bookSource.bookSourceUrl, "◇正文分页解析失败:$nextUrl ${e.localizedMessage}")
                    break
                }
                content.append("\n").append(nextPage.first)
                nextUrl = nextPage.second.firstOrNull().orEmpty()
            }
            debugLog?.log(bookSource.bookSourceUrl, "◇本章总页数:${visitedUrls.size}")
        }
        if (followUrls.size > 1) {
            coroutineContext.ensureActive()
            debugLog?.log(
                bookSource.bookSourceUrl,
                "◇并发解析正文,总页数:${followUrls.size}"
            )
            withContext(Dispatchers.IO) {
                val asyncArray = Array(followUrls.size) { index ->
                    async(Dispatchers.IO) {
                        val urlStr = followUrls[index]
                        val res = fetchPage(urlStr, book, bookSource, debugLog) ?: return@async null
                        if (isNextChapter(res.getUrl())) return@async null
                        val pageBody = res.body ?: run {
                            debugLog?.log(bookSource.bookSourceUrl, "◇正文分页响应为空:$urlStr")
                            return@async null
                        }
                        try {
                            analyzeContent(
                                book, urlStr, res.getUrl(), pageBody, contentRule, bookChapter,
                                bookSource, nextChapterUrl, printLog = false, debugLog = debugLog
                            ).first
                        } catch (e: Exception) {
                            coroutineContext.ensureActive()
                            debugLog?.log(
                                bookSource.bookSourceUrl,
                                "◇正文分页解析失败:$urlStr ${e.localizedMessage}"
                            )
                            null
                        }
                    }
                }
                asyncArray.forEach { coroutine ->
                    coroutineContext.ensureActive()
                    coroutine.await()?.let { pageContent ->
                        content.append("\n").append(pageContent)
                    }
                }
            }
        }
        val subContentRule = contentRule.subContent
        if (!subContentRule.isNullOrBlank()) {
            val rawSubContent = try {
                analyzeRule.getString(subContentRule).trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                debugLog?.log(
                    bookSource.bookSourceUrl,
                    "◇副文规则解析失败：${e.localizedMessage}"
                )
                null
            }
            if (!rawSubContent.isNullOrBlank()) {
                val subContent = resolveSubContent(
                    rawSubContent,
                    book,
                    bookChapter,
                    bookSource,
                    debugLog
                )
                if (!subContent.isNullOrBlank()) {
                    when {
                        book.type == BookType.audio -> {
                            bookChapter.putVariable("lyric", subContent)
                        }
                        book.type == BookType.video -> {
                            bookChapter.putVariable("danmaku", subContent)
                        }
                        book.isOnLineTxt() -> {
                            content.append("\n").append(subContent)
                        }
                    }
                }
            }
        }
        var contentStr = content.toString()
        val replaceRegex = contentRule.replaceRegex
        if (!replaceRegex.isNullOrEmpty()) {
            contentStr = analyzeRule.getString(replaceRegex, contentStr)
        }
        applyTitleOverride(analyzeRule, contentRule.title, bookChapter, debugLog)
        if (!bookChapter.isVolume && contentStr.isBlank()) {
            throw ContentEmptyException("内容为空")
        }
        coroutineContext.ensureActive()
        debugLog?.log(bookSource.bookSourceUrl, "┌获取章节名称")
        debugLog?.log(bookSource.bookSourceUrl, "└${bookChapter.title}")
        debugLog?.log(bookSource.bookSourceUrl, "┌获取正文内容 (长度：${contentStr.length})")
        if (contentStr.length > 300) {
            debugLog?.log(
                bookSource.bookSourceUrl,
                "└\n${contentStr.substring(0, 150)} ... " +
                        contentStr.substring(contentStr.length - 150)
            )
        } else {
            debugLog?.log(bookSource.bookSourceUrl, "└\n$contentStr")
        }
        return contentStr
    }

    private suspend fun resolveSubContent(
        rawValue: String,
        book: Book,
        bookChapter: BookChapter,
        bookSource: BookSource,
        debugLog: DebugLog?
    ): String? {
        if (!rawValue.startsWith("http://", true) && !rawValue.startsWith("https://", true)) {
            return rawValue
        }
        return try {
            AnalyzeUrl(
                rawValue,
                source = bookSource,
                ruleData = book,
                chapter = bookChapter,
                headerMapF = bookSource.getHeaderMap(),
                debugLog = debugLog
            ).getStrResponseAwait().body
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            coroutineContext.ensureActive()
            debugLog?.log(
                bookSource.bookSourceUrl,
                "◇副文请求失败:$rawValue ${e.localizedMessage}"
            )
            null
        }
    }

    private fun applyTitleOverride(
        analyzeRule: AnalyzeRule,
        titleRule: String?,
        chapter: BookChapter,
        debugLog: DebugLog?
    ) {
        if (titleRule.isNullOrBlank()) return
        val title = try {
            analyzeRule.getString(titleRule).trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            debugLog?.log("正文标题规则解析失败：${e.localizedMessage}")
            null
        }
        if (title.isNullOrBlank()) return
        val match = AppPattern.titleImageRegex.find(title)
        if (match == null) {
            chapter.title = title
            return
        }
        val titlePart = match.groupValues[1].trim()
        val imageUrl = match.groupValues[2].trim()
        if (titlePart.isNotEmpty()) {
            chapter.title = titlePart
        }
        if (imageUrl.isNotEmpty()) {
            chapter.imgUrl = imageUrl
        }
        debugLog?.log("正文标题覆盖：${chapter.title}")
    }

    private suspend fun fetchPage(
        urlStr: String,
        book: Book,
        bookSource: BookSource,
        debugLog: DebugLog?
    ): StrResponse? {
        coroutineContext.ensureActive()
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = bookSource,
            ruleData = book,
            headerMapF = bookSource.getHeaderMap(),
            debugLog = debugLog
        )
        return try {
            analyzeUrl.getStrResponseAwait()
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            debugLog?.log(
                bookSource.bookSourceUrl,
                "◇正文分页请求失败:$urlStr ${e.localizedMessage}"
            )
            null
        }
    }

    @Throws(Exception::class)
    private suspend fun analyzeContent(
        book: Book,
        baseUrl: String,
        redirectUrl: String,
        body: String,
        contentRule: ContentRule,
        chapter: BookChapter,
        bookSource: BookSource,
        nextChapterUrl: String?,
        printLog: Boolean = true,
        debugLog: DebugLog? = null
    ): Pair<String, List<String>> {
        val analyzeRule = AnalyzeRule(book, bookSource, debugLog)
        analyzeRule.setContent(body, baseUrl)
        analyzeRule.setCoroutineContext(coroutineContext)
        analyzeRule.chapter = chapter
        val rUrl = analyzeRule.setRedirectUrl(redirectUrl)
        analyzeRule.nextChapterUrl = nextChapterUrl
        val nextUrlList = arrayListOf<String>()
        // 制品在这里第二次调用 setChapter——字节码逐条比对确认不是反编译噪声，照抄。
        analyzeRule.chapter = chapter
        var content = MediaContentNormalizer.normalize(
            book = book,
            rawContent = analyzeRule.getString(contentRule.content),
            baseUrl = baseUrl,
            redirectUrl = rUrl
        )
        val nextUrlRule = contentRule.nextContentUrl
        if (!nextUrlRule.isNullOrEmpty()) {
            if (printLog) {
                debugLog?.log(bookSource.bookSourceUrl, "┌获取正文下一页链接")
            }
            analyzeRule.getStringList(nextUrlRule, isUrl = true)?.let {
                nextUrlList.addAll(it)
            }
            if (printLog) {
                debugLog?.log(bookSource.bookSourceUrl, "└${nextUrlList.joinToString("，")}")
            }
        }
        return Pair(content, nextUrlList)
    }
}
