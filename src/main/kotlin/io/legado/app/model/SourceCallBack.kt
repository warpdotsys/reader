package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.utils.isTrue
import kotlinx.coroutines.ensureActive
import java.net.URI
import kotlin.coroutines.coroutineContext

/**
 * 书源事件回调与购买动作。
 *
 * 与 Android 端保持同一组事件名和绑定：`event/result/book/chapter`，`source`
 * 与 `java` 由 [io.legado.app.data.entities.BaseSource.evalJSDetailed] 自动绑定。
 * 只有 `eventListener=true` 的源才会执行 `ruleContent.callBackJs`。
 */
object SourceCallBack {

    const val CLICK_AUTHOR = "clickAuthor"
    const val LONG_CLICK_AUTHOR = "longClickAuthor"
    const val CLICK_BOOK_NAME = "clickBookName"
    const val LONG_CLICK_BOOK_NAME = "longClickBookName"
    const val CLICK_CUSTOM_BUTTON = "clickCustomButton"
    const val LONG_CLICK_CUSTOM_BUTTON = "longClickCustomButton"
    const val CLICK_SHARE_BOOK = "clickShareBook"
    const val CLICK_CLEAR_CACHE = "clickClearCache"
    const val CLICK_COPY_BOOK_URL = "clickCopyBookUrl"
    const val CLICK_COPY_TOC_URL = "clickCopyTocUrl"
    const val CLICK_COPY_PLAY_URL = "clickCopyPlayUrl"
    const val CLICK_BOOK_LABEL = "clickBookLabel"
    const val LONG_CLICK_BOOK_LABEL = "longClickBookLabel"
    const val ADD_BOOK_SHELF = "addBookShelf"
    const val DEL_BOOK_SHELF = "delBookShelf"
    const val SAVE_READ = "saveRead"
    const val START_READ = "startRead"
    const val END_READ = "endRead"
    const val START_SHELF_REFRESH = "startShelfRefresh"
    const val END_SHELF_REFRESH = "endShelfRefresh"

    val knownEvents: Set<String> = setOf(
        CLICK_AUTHOR,
        LONG_CLICK_AUTHOR,
        CLICK_BOOK_NAME,
        LONG_CLICK_BOOK_NAME,
        CLICK_CUSTOM_BUTTON,
        LONG_CLICK_CUSTOM_BUTTON,
        CLICK_SHARE_BOOK,
        CLICK_CLEAR_CACHE,
        CLICK_COPY_BOOK_URL,
        CLICK_COPY_TOC_URL,
        CLICK_COPY_PLAY_URL,
        CLICK_BOOK_LABEL,
        LONG_CLICK_BOOK_LABEL,
        ADD_BOOK_SHELF,
        DEL_BOOK_SHELF,
        SAVE_READ,
        START_READ,
        END_READ,
        START_SHELF_REFRESH,
        END_SHELF_REFRESH
    )

    sealed class PayActionResult {
        data class Url(val url: String) : PayActionResult()
        object Reload : PayActionResult()
        object Completed : PayActionResult()
    }

    data class CallbackOutcome(
        val ran: Boolean,
        val value: Any?
    )

    fun isKnownEvent(event: String): Boolean = event in knownEvents

    suspend fun dispatchCallback(
        source: BookSource,
        book: Book?,
        chapter: BookChapter?,
        event: String,
        result: String?,
        userNameSpace: String
    ): CallbackOutcome {
        if (!isKnownEvent(event)) {
            throw IllegalArgumentException("不支持的书源事件：$event")
        }
        if (!source.eventListener) {
            return CallbackOutcome(false, null)
        }
        val script = source.contentRule.callBackJs?.trim().orEmpty()
        if (script.isEmpty()) {
            return CallbackOutcome(false, null)
        }
        prepareEntities(source, book, chapter, userNameSpace)
        coroutineContext.ensureActive()
        val evaluation = source.evalJSDetailed(script) {
            put("event", event)
            put("result", result)
            put("book", book)
            put("chapter", chapter)
        }
        evaluation.failure?.let { throw it }
        coroutineContext.ensureActive()
        return CallbackOutcome(true, evaluation.value)
    }

    suspend fun runPayAction(
        source: BookSource,
        book: Book,
        chapter: BookChapter,
        userNameSpace: String
    ): PayActionResult {
        val script = source.contentRule.payAction?.trim().orEmpty()
        if (script.isEmpty()) {
            throw IllegalStateException("这个书源没有配置购买操作")
        }
        prepareEntities(source, book, chapter, userNameSpace)
        coroutineContext.ensureActive()
        val evaluation = source.evalJSDetailed(script) {
            put("book", book)
            put("chapter", chapter)
            put("title", chapter.title)
            put("baseUrl", chapter.url)
            put("result", null)
            put("src", null)
        }
        evaluation.failure?.let { throw it }
        coroutineContext.ensureActive()
        val text = when (val value = evaluation.value) {
            null -> ""
            is Boolean -> value.toString()
            else -> value.toString().trim()
        }
        webUrlOrThrow(text)?.let { return PayActionResult.Url(it) }
        return if (text.isTrue()) PayActionResult.Reload else PayActionResult.Completed
    }

    private fun prepareEntities(
        source: BookSource,
        book: Book?,
        chapter: BookChapter?,
        userNameSpace: String
    ) {
        source.setUserNameSpace(userNameSpace)
        book?.setUserNameSpace(userNameSpace)
        chapter?.setUserNameSpace(userNameSpace)
    }

    private fun webUrlOrThrow(value: String): String? {
        if (value.isEmpty() || !schemePattern.containsMatchIn(value)) return null
        val uri = runCatching { URI(value) }.getOrNull()
        val scheme = uri?.scheme?.lowercase().orEmpty()
        if ((scheme == "http" || scheme == "https") && !uri?.host.isNullOrBlank()) {
            return uri.toString()
        }
        throw IllegalArgumentException("购买操作返回了不支持的链接协议")
    }

    private val schemePattern = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
}
