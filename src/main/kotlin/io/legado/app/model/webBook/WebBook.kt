package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.StrResponse
import io.legado.app.model.Debug
import io.legado.app.model.DebugLog
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeUrl
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mu.KLogger
import mu.KotlinLogging
import kotlin.coroutines.coroutineContext

/**
 * 网络书源调度器。
 *
 * 每个入口都先把自己的命名空间与调试器写到书源上（书源是共享对象，规则求值时的
 * `source` 变量依赖这两项），再走「构造 [AnalyzeUrl] → 取响应 → 交给对应解析器」的
 * 固定三段式。`loginCheckJs` 命中时先拿响应跑一遍校验脚本再解析。
 */
class WebBook(
    private val bookSource: BookSource,
    val debugLog: Boolean = true,
    var debugLogger: DebugLog? = null,
    var userNameSpace: String? = null
) {

    constructor(
        bookSourceString: String,
        debugLog: Boolean = true,
        debugLogger: DebugLog? = null,
        userNameSpace: String? = null
    ) : this(
        BookSource.fromJson(bookSourceString).getOrNull() ?: BookSource(),
        debugLog,
        debugLogger,
        userNameSpace
    )

    /**
     * 制品里本类对书源的**每一次**访问都是 `invokevirtual getBookSource()`（只有 [sourceUrl]
     * 直接读字段），这是类文件里验证过的形态：源码写成 `bookSource.xxx` 会编成 `getfield`，
     * 得不到这个形状。别把它改回属性访问。
     */
    fun getBookSource(): BookSource = bookSource

    val sourceUrl: String
        get() = bookSource.bookSourceUrl

    val debugger: DebugLog?
        get() {
            if (debugLogger != null) {
                return debugLogger
            }
            if (debugLog) {
                return Debug
            }
            return null
        }

    val userNS: String
        get() = userNameSpace ?: "unknow"

    /**
     * 上游行为：正常响应与异常分支都要执行 `loginCheckJs`。
     * 请求抛错时先构造真实 500 错误响应供脚本检查；若脚本返回 500、再次抛错
     * 或未配置脚本，则保留并抛出原始异常，不能把错误栈当正文解析。
     */
    private suspend fun getStrResponseWithLoginCheck(
        analyzeUrl: AnalyzeUrl,
        jsStr: String? = null,
        sourceRegex: String? = null
    ): StrResponse {
        val checkJs = getBookSource().loginCheckJs
        if (checkJs.isNullOrBlank()) {
            return analyzeUrl.getStrResponseAwait(jsStr, sourceRegex)
        }

        val gateKey = "${userNS}\u0000$sourceUrl"
        val requestRevision = CookieStore.revisionOf(userNS)
        val initialOutcome = try {
            Result.success(analyzeUrl.getStrResponseAwait(jsStr, sourceRegex))
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
            Result.failure(throwable)
        }

        return loginRecoveryGates.computeIfAbsent(gateKey) { Mutex() }.withLock {
            /*
             * 多个并发入口拿到同一过期响应时，只允许第一个请求执行真正会写 Cookie 的
             * loginCheckJs。后续请求若发现快照之后已有成功恢复，先带着新 Cookie 重放，
             * 避免严格单会话站点被重复登录互相顶掉。
             */
            val lastRecovery = loginRecoveryRevisions[gateKey]?.get() ?: 0L
            val outcome = if (lastRecovery > requestRevision) {
                try {
                    Result.success(analyzeUrl.getStrResponseAwait(jsStr, sourceRegex))
                } catch (throwable: Throwable) {
                    if (throwable is CancellationException) throw throwable
                    Result.failure(throwable)
                }
            } else {
                initialOutcome
            }
            if (outcome.isSuccess) {
                try {
                    evaluateLoginCheck(
                        analyzeUrl,
                        checkJs,
                        outcome.getOrThrow(),
                        gateKey
                    )
                } catch (throwable: Throwable) {
                    if (throwable is CancellationException) throw throwable
                    val errResponse = analyzeUrl.getErrStrResponse(throwable)
                    val checked = try {
                        evaluateLoginCheck(analyzeUrl, checkJs, errResponse, gateKey)
                    } catch (inner: Throwable) {
                        if (inner is CancellationException) throw inner
                        throw throwable
                    }
                    if (checked.code() == 500) throw throwable
                    checked
                }
            } else {
                val throwable = outcome.exceptionOrNull()
                    ?: IllegalStateException("WebBook 请求失败但未保留异常")
                if (throwable is CancellationException) throw throwable
                val errResponse = analyzeUrl.getErrStrResponse(throwable)
                val checked = try {
                    evaluateLoginCheck(analyzeUrl, checkJs, errResponse, gateKey)
                } catch (inner: Throwable) {
                    if (inner is CancellationException) throw inner
                    throw throwable
                }
                if (checked.code() == 500) throw throwable
                checked
            }
        }
    }

    private fun evaluateLoginCheck(
        analyzeUrl: AnalyzeUrl,
        checkJs: String,
        response: StrResponse,
        gateKey: String
    ): StrResponse {
        val before = CookieStore.revisionOf(userNS)
        try {
            return analyzeUrl.evalJS(checkJs, response) as StrResponse
        } finally {
            val after = CookieStore.revisionOf(userNS)
            if (after != before) {
                loginRecoveryRevisions.computeIfAbsent(gateKey) { AtomicLong() }.set(after)
            }
        }
    }

    suspend fun searchBook(
        key: String,
        page: Int? = 1
    ): List<SearchBook> {
        val variableBook = SearchBook()
        variableBook.setUserNameSpace(userNS)
        getBookSource().setUserNameSpace(userNS)
        getBookSource().setLogger(debugger)
        return getBookSource().searchUrl?.let { searchUrl ->
            val analyzeUrl = AnalyzeUrl(
                searchUrl,
                key,
                page,
                baseUrl = getBookSource().bookSourceUrl,
                source = getBookSource(),
                ruleData = variableBook,
                headerMapF = getBookSource().getHeaderMap(true),
                debugLog = debugger
            )
            val res = getStrResponseWithLoginCheck(analyzeUrl)
            BookList.analyzeBookList(
                res.body,
                getBookSource(),
                analyzeUrl,
                res.getUrl(),
                variableBook,
                true,
                debugLog = debugger
            ).map {
                it.tocHtml = ""
                it.infoHtml = ""
                it
            }
        } ?: arrayListOf()
    }

    suspend fun exploreBook(
        url: String,
        page: Int? = 1
    ): List<SearchBook> {
        val variableBook = SearchBook()
        variableBook.setUserNameSpace(userNS)
        getBookSource().setUserNameSpace(userNS)
        getBookSource().setLogger(debugger)
        val analyzeUrl = AnalyzeUrl(
            url,
            page = page,
            baseUrl = getBookSource().bookSourceUrl,
            source = getBookSource(),
            ruleData = variableBook,
            headerMapF = getBookSource().getHeaderMap(true),
            debugLog = debugger
        )
        val res = getStrResponseWithLoginCheck(analyzeUrl)
        return BookList.analyzeBookList(
            res.body,
            getBookSource(),
            analyzeUrl,
            res.getUrl(),
            variableBook,
            false,
            debugLog = debugger
        )
    }

    suspend fun getBookInfo(
        book: Book,
        canReName: Boolean = true
    ): Book {
        book.type = getBookSource().bookSourceType
        book.setUserNameSpace(userNS)
        getBookSource().setUserNameSpace(userNS)
        getBookSource().setLogger(debugger)
        if (!book.infoHtml.isNullOrEmpty()) {
            BookInfo.analyzeBookInfo(
                book,
                book.infoHtml,
                getBookSource(),
                book.bookUrl,
                book.bookUrl,
                canReName
            )
            return book
        }
        val analyzeUrl = AnalyzeUrl(
            book.bookUrl,
            baseUrl = getBookSource().bookSourceUrl,
            source = getBookSource(),
            ruleData = book,
            headerMapF = getBookSource().getHeaderMap(true),
            debugLog = debugger
        )
        val res = getStrResponseWithLoginCheck(analyzeUrl)
        BookInfo.analyzeBookInfo(
            book,
            res.body,
            getBookSource(),
            book.bookUrl,
            res.getUrl(),
            canReName,
            debugger
        )
        book.tocHtml = null
        return book
    }

    suspend fun getBookInfo(
        bookUrl: String,
        canReName: Boolean = true
    ): Book {
        val book = Book()
        book.bookUrl = bookUrl
        book.origin = getBookSource().bookSourceUrl
        book.originName = getBookSource().bookSourceName
        book.originOrder = getBookSource().customOrder
        book.type = getBookSource().bookSourceType
        book.setUserNameSpace(userNS)
        return getBookInfo(book, canReName)
    }

    suspend fun runPreUpdateJs(book: Book): Result<Unit> {
        return try {
            val js = getBookSource().ruleToc?.preUpdateJs
            if (!js.isNullOrBlank()) {
                val result = AnalyzeRule(
                    book,
                    getBookSource(),
                    debugger,
                    preUpdateJs = true
                ).setCoroutineContext(coroutineContext).evalJSDetailed(js)
                result.failure?.let { throw it }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn(
                "执行 preUpdateJs 失败 书源:{}：{}",
                getBookSource().bookSourceName,
                e.toString()
            )
            Result.failure(e)
        }
    }

    suspend fun getChapterList(
        book: Book,
        runPreUpdateJs: Boolean = false
    ): List<BookChapter> {
        book.type = getBookSource().bookSourceType
        book.setUserNameSpace(userNS)
        getBookSource().setUserNameSpace(userNS)
        getBookSource().setLogger(debugger)
        if (runPreUpdateJs) {
            this.runPreUpdateJs(book).getOrThrow()
        }
        if (book.bookUrl == book.tocUrl) {
            if (!book.tocHtml.isNullOrEmpty()) {
                return BookChapterList.analyzeChapterList(
                    book,
                    book.tocHtml,
                    getBookSource(),
                    book.tocUrl,
                    book.tocUrl
                )
            }
        }
        val analyzeUrl = AnalyzeUrl(
            book.tocUrl,
            baseUrl = book.bookUrl,
            source = getBookSource(),
            ruleData = book,
            headerMapF = getBookSource().getHeaderMap(true),
            debugLog = debugger
        )
        val res = getStrResponseWithLoginCheck(analyzeUrl)
        return BookChapterList.analyzeChapterList(
            book,
            res.body,
            getBookSource(),
            book.tocUrl,
            res.getUrl(),
            debugger
        )
    }

    suspend fun getBookContent(
        book: Book,
        bookChapter: BookChapter,
        nextChapterUrl: String? = null
    ): String {
        book.setUserNameSpace(userNS)
        getBookSource().setUserNameSpace(userNS)
        getBookSource().setLogger(debugger)
        if (getBookSource().contentRule.content.isNullOrEmpty()) {
            debugger?.log(getBookSource().bookSourceUrl, "⇒正文规则为空,使用章节链接: ${bookChapter.url}")
            return bookChapter.url
        }
        if (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title)) {
            debugger?.log(getBookSource().bookSourceUrl, "⇒一级目录正文不解析规则")
            return bookChapter.tag ?: ""
        }
        logger.info("bookChapterUrl: {}", bookChapter.url, bookChapter.getAbsoluteURL())
        val analyzeUrl = AnalyzeUrl(
            bookChapter.getAbsoluteURL(),
            baseUrl = book.tocUrl,
            source = getBookSource(),
            ruleData = book,
            chapter = bookChapter,
            headerMapF = getBookSource().getHeaderMap(true),
            debugLog = debugger
        )
        val res = getStrResponseWithLoginCheck(
            analyzeUrl,
            getBookSource().contentRule.webJs,
            getBookSource().contentRule.sourceRegex
        )
        return BookContent.analyzeContent(
            res.body,
            book,
            bookChapter,
            getBookSource(),
            bookChapter.url,
            res.getUrl(),
            nextChapterUrl,
            debugger
        )
    }

    suspend fun preciseSearch(name: String, author: String): Result<Book> = runCatching {
        searchBook(name).firstOrNull {
            it.name == name && it.author == author
        }?.let { searchBook ->
            var book = searchBook.toBook()
            if (book.tocUrl.isBlank()) {
                book = getBookInfo(book, false)
            }
            book
        } ?: throw NoStackTraceException("未搜索到 $name($author) 书籍")
    }

    private companion object {
        val loginRecoveryGates = ConcurrentHashMap<String, Mutex>()
        val loginRecoveryRevisions = ConcurrentHashMap<String, AtomicLong>()
    }
}

private val logger: KLogger = KotlinLogging.logger { }
