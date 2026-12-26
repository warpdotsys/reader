package io.legado.app.data.entities

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.ReviewRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.help.SourceAnalyzer
import io.legado.app.model.DebugLog
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.io.InputStream

@JsonIgnoreProperties(
    value = [
        "headerMap", "source", "_userNameSpace", "userNameSpace",
        "loginHeader", "loginHeaderMap", "loginInfo", "loginInfoMap"
    ]
)
data class BookSource(
    var bookSourceUrl: String = "",
    var bookSourceName: String = "",
    var bookSourceGroup: String? = null,
    var bookSourceType: Int = 0,
    var bookUrlPattern: String? = null,
    var customOrder: Int = 0,
    var enabled: Boolean = true,
    var enabledExplore: Boolean = true,
    override var enabledCookieJar: Boolean? = false,
    override var concurrentRate: String? = null,
    override var header: String? = null,
    override var loginUrl: String? = null,
    override var loginUi: String? = null,
    var loginCheckJs: String? = null,
    var coverDecodeJs: String? = null,
    override var jsLib: String? = null,
    var eventListener: Boolean = false,
    var bookSourceComment: String? = null,
    var variableComment: String? = null,
    var lastUpdateTime: Long = 0L,
    var respondTime: Long = 180000L,
    var weight: Int = 0,
    var exploreUrl: String? = null,
    var exploreScreen: String? = null,
    var ruleExplore: ExploreRule? = null,
    var searchUrl: String? = null,
    var ruleSearch: SearchRule? = null,
    var ruleBookInfo: BookInfoRule? = null,
    var ruleToc: TocRule? = null,
    var ruleContent: ContentRule? = null,
    var ruleReview: ReviewRule? = null,
    var customButton: Boolean = false
) : BaseSource {

    private var searchRuleV: SearchRule? = null
    private var exploreRuleV: ExploreRule? = null
    private var bookInfoRuleV: BookInfoRule? = null
    private var tocRuleV: TocRule? = null
    private var contentRuleV: ContentRule? = null

    @Transient
    private var _userNameSpace: String = ""

    @Transient
    private var debugLog: DebugLog? = null

    override val key: String
        get() = bookSourceUrl

    override val tag: String
        get() = bookSourceName

    override val userNameSpace: String
        get() = _userNameSpace

    override val logger: DebugLog?
        get() = debugLog

    fun setUserNameSpace(nameSpace: String) {
        _userNameSpace = nameSpace
    }

    fun setLogger(logger: DebugLog?) {
        debugLog = logger
    }

    val bookInfoRule: BookInfoRule
        get() = ruleBookInfo ?: BookInfoRule()

    val contentRule: ContentRule
        get() = ruleContent ?: ContentRule()

    val searchRule: SearchRule
        get() = ruleSearch ?: SearchRule()

    val tocRule: TocRule
        get() = ruleToc ?: TocRule()

    val exploreRule: ExploreRule
        get() = ruleExplore ?: ExploreRule()

    fun equal(source: BookSource): Boolean {
        return equal(bookSourceName, source.bookSourceName) &&
            equal(bookSourceUrl, source.bookSourceUrl) &&
            equal(bookSourceGroup, source.bookSourceGroup) &&
            bookSourceType == source.bookSourceType &&
            equal(bookUrlPattern, source.bookUrlPattern) &&
            enabled == source.enabled &&
            enabledExplore == source.enabledExplore &&
            enabledCookieJar == source.enabledCookieJar &&
            equal(header, source.header) &&
            equal(loginUrl, source.loginUrl) &&
            equal(loginUi, source.loginUi) &&
            equal(loginCheckJs, source.loginCheckJs) &&
            equal(coverDecodeJs, source.coverDecodeJs) &&
            equal(jsLib, source.jsLib) &&
            eventListener == source.eventListener &&
            customButton == source.customButton &&
            equal(variableComment, source.variableComment) &&
            equal(exploreScreen, source.exploreScreen) &&
            equal(exploreUrl, source.exploreUrl) &&
            equal(searchUrl, source.searchUrl) &&
            searchRule == source.searchRule &&
            exploreRule == source.exploreRule &&
            bookInfoRule == source.bookInfoRule &&
            tocRule == source.tocRule &&
            contentRule == source.contentRule &&
            ruleReview == source.ruleReview
    }

    private fun equal(a: String?, b: String?): Boolean {
        return a == b || (a.isNullOrEmpty() && b.isNullOrEmpty())
    }

    override fun equals(other: Any?): Boolean {
        return if (other is BookSource) {
            other.bookSourceUrl == bookSourceUrl
        } else {
            false
        }
    }

    override fun hashCode(): Int {
        return bookSourceUrl.hashCode()
    }

    data class ExploreKind(
        var title: String,
        var url: String? = null
    )

    companion object {

        fun fromJson(json: String): Result<BookSource> {
            return SourceAnalyzer.jsonToBookSource(json)
        }

        fun fromJsonArray(json: String): Result<List<BookSource>> {
            return SourceAnalyzer.jsonToBookSources(json)
        }

        fun fromJsonArray(inputStream: InputStream): Result<List<BookSource>> {
            return SourceAnalyzer.jsonToBookSources(inputStream)
        }
    }

    class Converters {

        fun searchRuleToString(searchRule: SearchRule?): String {
            return GSON.toJson(searchRule)
        }

        fun stringToSearchRule(json: String?): SearchRule? {
            return GSON.fromJsonObject<SearchRule>(json).getOrNull()
        }

        fun exploreRuleToString(exploreRule: ExploreRule?): String {
            return GSON.toJson(exploreRule)
        }

        fun stringToExploreRule(json: String?): ExploreRule? {
            return GSON.fromJsonObject<ExploreRule>(json).getOrNull()
        }

        fun bookInfoRuleToString(bookInfoRule: BookInfoRule?): String {
            return GSON.toJson(bookInfoRule)
        }

        fun stringToBookInfoRule(json: String?): BookInfoRule? {
            return GSON.fromJsonObject<BookInfoRule>(json).getOrNull()
        }

        fun tocRuleToString(tocRule: TocRule?): String {
            return GSON.toJson(tocRule)
        }

        fun stringToTocRule(json: String?): TocRule? {
            return GSON.fromJsonObject<TocRule>(json).getOrNull()
        }

        fun contentRuleToString(contentRule: ContentRule?): String {
            return GSON.toJson(contentRule)
        }

        fun stringToContentRule(json: String?): ContentRule? {
            return GSON.fromJsonObject<ContentRule>(json).getOrNull()
        }
    }
}
