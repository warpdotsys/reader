package io.legado.app.model.analyzeRule

import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/**
 * 带附加属性的 URL。
 *
 * 书源规则里有些 URL 后面会跟一段 JSON，用来覆盖本次请求的选项，形如：
 *
 *   https://example.com/api,{"method":"POST","body":"a=1","headers":{"X-Token":"..."}}
 *
 * 这个类把它拆成两部分：干净的 URL 和那份属性表。
 * AnalyzeUrl 在发请求前会读这份属性，用它覆盖书源里配的默认值。
 */
@Suppress("unused")
class CustomUrl(url: String) {

    private val mUrl: String
    private val attribute = hashMapOf<String, Any>()

    init {
        val urlMatcher = AnalyzeUrl.paramPattern.matcher(url)
        mUrl = if (urlMatcher.find()) {
            val attr = url.substring(urlMatcher.end())
            GSON.fromJsonObject<Map<String, Any>>(attr).getOrNull()?.let {
                attribute.putAll(it)
            }
            url.take(urlMatcher.start())
        } else {
            url
        }
    }

    /** 设置一项属性；传 null 表示删除 */
    fun putAttribute(key: String, value: Any?): CustomUrl {
        if (value == null) {
            attribute.remove(key)
        } else {
            attribute[key] = value
        }
        return this
    }

    /** 去掉尾部属性后的 URL */
    fun getUrl(): String {
        return mUrl
    }

    /** 附加属性表；没有则为空 */
    fun getAttr(): Map<String, Any> {
        return attribute
    }

    override fun toString(): String {
        if (attribute.isEmpty()) {
            return mUrl
        }
        return mUrl + "," + GSON.toJson(attribute)
    }

}
