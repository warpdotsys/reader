package io.legado.app.help.http

import io.legado.app.help.http.api.CookieManager
import io.legado.app.utils.ACache

class CookieStore(private val userNameSpace: String) : CookieManager {

    private val delegate = StructuredCookieStore(userNameSpace)

    val cacheInstance: ACache
        get() = delegate.cacheInstance

    fun getUserNameSpace(): String {
        return userNameSpace
    }

    override fun setCookie(url: String, cookie: String?) {
        delegate.setCookie(url, cookie)
    }

    override fun replaceCookie(url: String, cookie: String) {
        delegate.replaceCookie(url, cookie)
    }

    override fun getCookie(url: String): String {
        return delegate.getCookie(url)
    }

    fun getKey(url: String, key: String): String {
        return delegate.getKey(url, key)
    }

    override fun removeCookie(url: String) {
        delegate.removeCookie(url)
    }

    override fun cookieToMap(cookie: String): MutableMap<String, String> {
        return delegate.cookieToMap(cookie)
    }

    override fun mapToCookie(cookieMap: Map<String, String>?): String? {
        return delegate.mapToCookie(cookieMap)
    }

    fun saveSetCookie(
        bucket: String,
        requestUrl: String,
        setCookieHeader: String,
        context: CookieRequestContext? = null
    ): Boolean = delegate.saveSetCookie(bucket, requestUrl, setCookieHeader, context)

    fun saveSetCookie(requestUrl: String, setCookieHeader: String): Boolean =
        delegate.saveSetCookie(requestUrl, setCookieHeader)

    fun getCookiesForUrl(
        bucket: String,
        requestUrl: String,
        context: CookieRequestContext = CookieRequestContext()
    ): List<StoredCookie> = delegate.getCookiesForUrl(bucket, requestUrl, context)

    fun getCookieHeader(
        bucket: String,
        requestUrl: String,
        context: CookieRequestContext = CookieRequestContext()
    ): String = delegate.getCookieHeader(bucket, requestUrl, context)

    fun matchCookies(
        cookies: List<StoredCookie>,
        requestUrl: String,
        context: CookieRequestContext = CookieRequestContext()
    ): List<StoredCookie> = delegate.matchCookies(cookies, requestUrl, context)

    fun parseFixedCookieHeader(requestUrl: String, cookieHeader: String?): List<StoredCookie> =
        delegate.parseFixedCookieHeader(requestUrl, cookieHeader)

    fun getStoredCookies(bucket: String): List<StoredCookie> =
        delegate.getStoredCookies(bucket)

    fun clear() {
        delegate.clear()
    }

    fun revision(): Long = delegate.revision()

    companion object {
        fun revisionOf(userNameSpace: String): Long =
            StructuredCookieStore.revisionOf(userNameSpace)
    }
}
