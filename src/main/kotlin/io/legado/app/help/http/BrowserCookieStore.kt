package io.legado.app.help.http

import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.help.http.api.CookieManager
import io.legado.app.utils.ACache
import io.legado.app.utils.GSON
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.fromJsonArray
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.math.BigInteger
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class CookieSameSite {
    STRICT, LAX, NONE, UNSPECIFIED
}

/**
 * 浏览器 Cookie 的可持久化模型。
 *
 * [bucketScoped] 用于兼容旧版 `cookie.replaceCookie("example.com_cookieJar", ...)`
 * 这类没有请求 URL 的按域键调用；带 Set-Cookie 属性的新路径使用真实 Domain/Path 匹配。
 */
data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val hostOnly: Boolean,
    val secure: Boolean,
    val httpOnly: Boolean,
    val persistent: Boolean,
    val expiresAt: Long,
    val sameSite: CookieSameSite,
    val bucketScoped: Boolean = false,
    val partitioned: Boolean = false,
    val partitionKey: String? = null
) {
    fun toOkHttpCookie(): Cookie {
        val builder = Cookie.Builder()
            .name(name)
            .value(value)
        if (hostOnly) builder.hostOnlyDomain(domain) else builder.domain(domain)
        builder.path(path)
        if (secure) builder.secure()
        if (httpOnly) builder.httpOnly()
        if (persistent) builder.expiresAt(expiresAt)
        return builder.build()
    }
}

data class CookieRequestContext(
    val topLevelSite: String? = null,
    val isTopLevelNavigation: Boolean = true,
    val method: String = "GET"
)

private fun StoredCookie.identityKey(): String =
    "$name\u0000${domain.lowercase(Locale.ROOT)}\u0000$path\u0000" +
        (if (partitioned) partitionKey.orEmpty() else "")

/**
 * OkHttp CookieJar 与 CookieStore 的桥。
 *
 * OkHttp 会在每次请求（包括重定向的下一跳）调用 [loadForRequest]；原始 Set-Cookie
 * 由 OkHttpUtils 的网络拦截器通过 [recordResponse] 回写，避免丢失 SameSite，也能在
 * 302/303 改 GET 或 307/308 保持 POST 后按真实下一跳方法判断。
 */
class BrowserCookieJar(
    private val cookieStore: CookieStore,
    private val jarBucket: String,
    private val manualBucket: String?,
    private val includeStoredJar: Boolean,
    private val fixedCookies: List<StoredCookie>,
    initialUrl: String,
    initialMethod: String,
    private val topLevelNavigation: Boolean = true
) : CookieJar, RawResponseCookieRecorder {

    private data class PendingRedirect(val url: HttpUrl, val method: String)

    private val initialTopLevelSite = initialUrl
    private val initialRequestMethod = initialMethod.uppercase(Locale.ROOT)
    @Volatile
    private var pendingRedirect: PendingRedirect? = null

    private fun requestContextFor(url: HttpUrl): CookieRequestContext {
        val pending = pendingRedirect
        val method = if (pending != null && pending.url == url) {
            pending.method
        } else {
            if (pending != null) pendingRedirect = null
            initialRequestMethod
        }
        return CookieRequestContext(
            topLevelSite = initialTopLevelSite,
            isTopLevelNavigation = topLevelNavigation,
            method = method
        )
    }

    fun loadStoredForRequest(url: HttpUrl): List<StoredCookie> {
        val requestContext = requestContextFor(url)
        val manualCookies = manualBucket
            ?.let { cookieStore.getCookiesForUrl(it, url.toString(), requestContext) }
            .orEmpty()
        val jarCookies = if (includeStoredJar) {
            cookieStore.getCookiesForUrl(jarBucket, url.toString(), requestContext)
        } else {
            emptyList()
        }
        val matchingFixed = cookieStore.matchCookies(fixedCookies, url.toString(), requestContext)
        val fixedNames = matchingFixed.mapTo(HashSet()) { it.name }
        val merged = LinkedHashMap<String, StoredCookie>()
        jarCookies.forEach { cookie ->
            if (cookie.name !in fixedNames) {
                merged[cookie.identityKey()] = cookie
            }
        }
        /* 显式写入的兼容 Cookie 应覆盖自动 CookieJar 中的同名同路径值。 */
        manualCookies.forEach { cookie ->
            if (cookie.name !in fixedNames) {
                merged[cookie.identityKey()] = cookie
            }
        }
        matchingFixed.forEach { merged[it.identityKey()] = it }
        return merged.values
            .sortedWith(compareByDescending<StoredCookie> { it.path.length })
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        loadStoredForRequest(url).map { it.toOkHttpCookie() }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        // 原始响应头由 recordResponse 保存，以保留 SameSite 与重定向方法。
    }

    override fun recordResponse(
        url: HttpUrl,
        requestMethod: String,
        responseCode: Int,
        location: String?,
        setCookieHeaders: List<String>
    ) {
        if (includeStoredJar && setCookieHeaders.isNotEmpty()) {
            val context = CookieRequestContext(
                topLevelSite = initialTopLevelSite,
                isTopLevelNavigation = topLevelNavigation,
                method = requestMethod.uppercase(Locale.ROOT)
            )
            setCookieHeaders.forEach { header ->
                cookieStore.saveSetCookie(jarBucket, url.toString(), header, context)
            }
        }
        pendingRedirect = followableRedirect(url, requestMethod, responseCode, location)
    }

    private fun followableRedirect(
        url: HttpUrl,
        requestMethod: String,
        responseCode: Int,
        location: String?
    ): PendingRedirect? {
        if (location.isNullOrBlank() ||
            responseCode !in REDIRECT_RESPONSE_CODES
        ) {
            return null
        }
        val target = url.resolve(location) ?: return null
        if (target.scheme != "http" && target.scheme != "https") return null
        if (url.isHttps && !target.isHttps) return null
        val method = if (responseCode in GET_CONVERTING_REDIRECT_CODES &&
            !requestMethod.equals("PROPFIND", ignoreCase = true)
        ) {
            "GET"
        } else {
            requestMethod.uppercase(Locale.ROOT)
        }
        return PendingRedirect(
            target.newBuilder().fragment(null).build(),
            method
        )
    }

    companion object {
        private val REDIRECT_RESPONSE_CODES = setOf(300, 301, 302, 303, 307, 308)
        private val GET_CONVERTING_REDIRECT_CODES = setOf(300, 301, 302, 303)
    }
}

class StructuredCookieStore(private val userNameSpace: String) : CookieManager {

    val cacheInstance: ACache

    init {
        val cacheDir =
            File(ReaderAdapterHelper.getAdapter().getWorkDir("storage", "cache", "cookie", userNameSpace))
        cacheInstance = ACache.get(cacheDir, 50000000L, 1000000)
    }

    private fun keyOf(urlOrKey: String): String {
        val value = urlOrKey.trim()
        return if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
            NetworkUtils.getSubDomain(value)
        } else {
            value
        }
    }

    private fun lockFor(bucket: String): Any =
        bucketLocks.computeIfAbsent("$userNameSpace\u0000$bucket") { Any() }

    private inline fun <T> withBucketLock(bucket: String, block: () -> T): T =
        synchronized(lockFor(bucket), block)

    private fun structuredKey(bucket: String): String = "$STRUCTURED_KEY_PREFIX$bucket"

    private fun loadCookiesLocked(bucket: String): MutableList<StoredCookie> {
        val structuredKey = structuredKey(bucket)
        val json = cacheInstance.getAsString(structuredKey)
        if (json != null) {
            val parsed = GSON.fromJsonArray<StoredCookie>(json).getOrNull()
            if (parsed != null) {
                return parsed.toMutableList()
            }
            cacheInstance.remove(structuredKey)
        }

        val legacy = cacheInstance.getAsString(bucket)
        if (legacy.isNullOrBlank()) {
            return ArrayList()
        }
        val baseDomain = bucket.removeSuffix("_cookieJar").lowercase(Locale.ROOT)
        val migrated = cookieToMap(legacy)
            .filterKeys { it.lowercase(Locale.ROOT) !in COOKIE_ATTRIBUTE_NAMES }
            .map { (name, value) ->
                StoredCookie(
                    name = name,
                    value = value,
                    domain = baseDomain,
                    path = "/",
                    hostOnly = false,
                    secure = false,
                    httpOnly = false,
                    persistent = false,
                    expiresAt = 0L,
                    sameSite = CookieSameSite.UNSPECIFIED,
                    bucketScoped = true
                )
            }
        cacheInstance.remove(bucket)
        persistCookiesLocked(bucket, migrated)
        return migrated.toMutableList()
    }

    private fun persistCookiesLocked(bucket: String, cookies: List<StoredCookie>) {
        cacheInstance.remove(bucket)
        val structuredKey = structuredKey(bucket)
        if (cookies.isEmpty()) {
            cacheInstance.remove(structuredKey)
        } else {
            cacheInstance.put(structuredKey, GSON.toJson(cookies))
        }
        revisionCounter(userNameSpace).incrementAndGet()
    }

    fun revision(): Long = revisionCounter(userNameSpace).get()

    private fun StoredCookie.isExpired(now: Long = System.currentTimeMillis()): Boolean =
        persistent && expiresAt <= now

    private fun loadActiveCookiesLocked(bucket: String): MutableList<StoredCookie> {
        val all = loadCookiesLocked(bucket)
        val active = all.filterNot { it.isExpired() }.toMutableList()
        val quotaChanged = enforceCookieQuotas(active)
        if (active.size != all.size || quotaChanged) {
            persistCookiesLocked(bucket, active)
        }
        return active
    }

    /**
     * 解析并保存单条 Set-Cookie，应用 Domain/Path/Expires/Max-Age/Secure 与 SameSite。
     * 返回 false 表示响应头无法解析，或 `SameSite=None` 缺少 Secure。
     */
    fun saveSetCookie(
        bucket: String,
        requestUrl: String,
        setCookieHeader: String,
        context: CookieRequestContext? = null
    ): Boolean {
        val httpUrl = requestUrl.toHttpUrlOrNull() ?: return false
        val normalizedHeader = normalizeSetCookieHeader(httpUrl, setCookieHeader) ?: return false
        val parsed = Cookie.parse(httpUrl, normalizedHeader) ?: return false
        val attributes = parseSetCookieAttributes(normalizedHeader)
        val secureOrigin = isSecureOrigin(httpUrl)
        if (!prefixAllows(parsed, secureOrigin, attributes)) {
            return false
        }
        if (parsed.secure && !secureOrigin) {
            return false
        }
        if (cookiePairByteSize(parsed) > MAX_COOKIE_PAIR_BYTES) {
            return false
        }
        val partitioned = attributes.containsKey("partitioned")
        if (partitioned && !parsed.secure) {
            return false
        }
        val sameSite = parseSameSite(normalizedHeader)
        if (sameSite == CookieSameSite.NONE && !parsed.secure) {
            return false
        }
        val now = System.currentTimeMillis()
        val publicSuffixDomain = attributes["domain"] != null && runCatching {
            httpUrl.newBuilder()
                .host(parsed.domain)
                .build()
                .topPrivateDomain() == null
        }.getOrDefault(false)
        val partitionKey = if (partitioned) {
            context?.topLevelSite
                ?.takeIf { it.isNotBlank() }
                ?.let(::normalizeSite)
                ?: siteKey(httpUrl)
        } else {
            null
        }
        val stored = StoredCookie(
            name = parsed.name,
            value = parsed.value,
            domain = parsed.domain.trimStart('.').lowercase(Locale.ROOT),
            path = parsed.path.ifEmpty { "/" },
            // RFC6265bis：Domain 本身是公共后缀且等于请求 host 时忽略 Domain，
            // 降级为 host-only；OkHttp 只在 host != domain 时检查 PSL，需在此补齐。
            hostOnly = parsed.hostOnly || publicSuffixDomain,
            secure = parsed.secure,
            httpOnly = parsed.httpOnly,
            persistent = parsed.persistent,
            expiresAt = if (parsed.persistent) {
                minOf(parsed.expiresAt, now + MAX_PERSISTENT_COOKIE_LIFETIME_MS)
            } else {
                parsed.expiresAt
            },
            sameSite = sameSite,
            bucketScoped = false,
            partitioned = partitioned,
            partitionKey = partitionKey
        )
        withBucketLock(bucket) {
            val cookies = loadActiveCookiesLocked(bucket)
            val identity = stored.identityKey()
            cookies.removeAll { it.identityKey() == identity }
            if (!stored.isExpired(now)) {
                cookies.add(stored)
            }
            enforceCookieQuotas(cookies)
            persistCookiesLocked(bucket, cookies)
        }
        return true
    }

    private data class RawCookieAttribute(
        val name: String,
        val value: String,
        val hasValue: Boolean
    )

    /**
     * OkHttp 会把最后一个非法 Max-Age/Expires 当成“未出现”，但 Chrome 会用它覆盖前值
     * （最终无该属性）；空 Domain 会被 Chrome 当成 host-only，非空非法 Domain 则拒绝整条。
     * 这里在解析前按“最后一个属性生效”的浏览器语义规范化，未知属性保持原顺序。
     */
    private fun normalizeSetCookieHeader(httpUrl: HttpUrl, header: String): String? {
        val segments = header.split(';')
        if (segments.isEmpty()) return null
        val cookiePair = segments.first().trim()
        if (cookiePair.isEmpty()) return null

        val attributes = ArrayList<RawCookieAttribute>()
        for (index in 1 until segments.size) {
            val part = segments[index].trim()
            if (part.isEmpty()) continue
            val separator = part.indexOf('=')
            val rawName = if (separator >= 0) part.substring(0, separator) else part
            val name = rawName.trim().lowercase(Locale.ROOT)
            if (name.isEmpty()) continue
            attributes.add(
                RawCookieAttribute(
                    name = name,
                    value = if (separator >= 0) part.substring(separator + 1).trim() else "",
                    hasValue = separator >= 0
                )
            )
        }

        val kept = attributes.filterTo(ArrayList()) {
            it.name != "expires" && it.name != "max-age" && it.name != "domain"
        }

        attributes.lastOrNull { it.name == "expires" }?.takeIf { it.value.isNotEmpty() }?.let {
            kept.add(RawCookieAttribute("expires", it.value, true))
        }
        attributes.lastOrNull { it.name == "max-age" }?.let { maxAge ->
            val normalized = normalizeMaxAge(maxAge.value) ?: return@let
            kept.add(RawCookieAttribute("max-age", normalized, true))
        }
        attributes.lastOrNull { it.name == "domain" }?.let { domain ->
            val rawDomain = domain.value.trim()
            if (rawDomain.isNotEmpty()) {
                val candidate = rawDomain.removePrefix(".")
                if (candidate.isEmpty() || candidate.startsWith(".")) return null
                if (runCatching {
                        httpUrl.newBuilder().host(candidate).build()
                    }.isFailure
                ) {
                    return null
                }
                kept.add(RawCookieAttribute("domain", rawDomain, true))
            }
        }

        val result = StringBuilder(cookiePair)
        for (attribute in kept) {
            result.append("; ").append(attribute.name)
            if (attribute.hasValue) {
                result.append('=').append(attribute.value)
            }
        }
        return result.toString()
    }

    private fun normalizeMaxAge(rawValue: String): String? {
        val value = rawValue.trim()
        if (!MAX_AGE_PATTERN.matches(value)) return null
        val seconds = runCatching { BigInteger(value) }.getOrNull() ?: return null
        return when {
            seconds.signum() < 0 -> "-1"
            seconds.signum() == 0 -> "0"
            seconds > BigInteger.valueOf(MAX_PERSISTENT_COOKIE_LIFETIME_SECONDS) ->
                MAX_PERSISTENT_COOKIE_LIFETIME_SECONDS.toString()
            else -> seconds.toString()
        }
    }

    /**
     * Chrome 按可注册域计数：单域最多 180 条，超过后批量淘汰到 150 条。
     * 既有顺序即创建/覆盖顺序，先写入的 Cookie 先淘汰；不同子域共用额度。
     */
    private fun enforceCookieQuotas(cookies: MutableList<StoredCookie>): Boolean {
        if (cookies.size <= MAX_COOKIES_PER_DOMAIN) return false
        val indicesByDomain = LinkedHashMap<String, MutableList<Int>>()
        cookies.forEachIndexed { index, cookie ->
            indicesByDomain
                .getOrPut(quotaDomain(cookie.domain)) { ArrayList() }
                .add(index)
        }
        val removeIndices = HashSet<Int>()
        for (indices in indicesByDomain.values) {
            if (indices.size > MAX_COOKIES_PER_DOMAIN) {
                val removeCount = indices.size - COOKIES_AFTER_PURGE
                for (index in indices.take(removeCount)) {
                    removeIndices.add(index)
                }
            }
        }
        if (removeIndices.isEmpty()) return false
        val retained = cookies.filterIndexed { index, _ -> index !in removeIndices }
        cookies.clear()
        cookies.addAll(retained)
        return true
    }

    private fun quotaDomain(rawDomain: String): String {
        val host = rawDomain.trim().trimStart('.').trimEnd('.').lowercase(Locale.ROOT)
        if (host.isEmpty() || isIpLiteral(host)) return host
        return "http://$host".toHttpUrlOrNull()?.topPrivateDomain() ?: host
    }

    fun saveSetCookie(requestUrl: String, setCookieHeader: String): Boolean =
        saveSetCookie(keyOf(requestUrl), requestUrl, setCookieHeader)

    fun getStoredCookies(bucket: String): List<StoredCookie> {
        return withBucketLock(bucket) {
            loadActiveCookiesLocked(bucket).toList()
        }
    }

    fun getCookiesForUrl(
        bucket: String,
        requestUrl: String,
        context: CookieRequestContext = CookieRequestContext()
    ): List<StoredCookie> {
        val httpUrl = requestUrl.toHttpUrlOrNull() ?: return emptyList()
        val cookies = withBucketLock(bucket) {
            loadActiveCookiesLocked(bucket).toList()
        }
        return cookies
            .filter { matchesRequest(it, bucket, httpUrl, context) }
            .sortedWith(compareByDescending<StoredCookie> { it.path.length })
    }

    fun getCookieHeader(
        bucket: String,
        requestUrl: String,
        context: CookieRequestContext = CookieRequestContext()
    ): String {
        return getCookiesForUrl(bucket, requestUrl, context)
            .joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun matchCookies(
        cookies: List<StoredCookie>,
        requestUrl: String,
        context: CookieRequestContext = CookieRequestContext()
    ): List<StoredCookie> {
        val httpUrl = requestUrl.toHttpUrlOrNull() ?: return emptyList()
        return cookies.filter { matchesRequest(it, "", httpUrl, context) }
    }

    fun parseFixedCookieHeader(requestUrl: String, cookieHeader: String?): List<StoredCookie> {
        val httpUrl = requestUrl.toHttpUrlOrNull() ?: return emptyList()
        if (cookieHeader.isNullOrBlank()) return emptyList()
        return cookieToMap(cookieHeader).map { (name, value) ->
            StoredCookie(
                name = name,
                value = value,
                domain = httpUrl.host.lowercase(Locale.ROOT),
                path = "/",
                hostOnly = true,
                secure = false,
                httpOnly = false,
                persistent = false,
                expiresAt = 0L,
                sameSite = CookieSameSite.UNSPECIFIED,
                bucketScoped = false
            )
        }
    }

    private fun matchesRequest(
        cookie: StoredCookie,
        bucket: String,
        httpUrl: HttpUrl,
        context: CookieRequestContext
    ): Boolean {
        if (cookie.isExpired()) return false
        if (cookie.secure && !isSecureOrigin(httpUrl)) return false
        if (!pathMatches(cookie.path, httpUrl.encodedPath)) return false

        val sameSite: Boolean
        if (cookie.bucketScoped) {
            if (bucket.isEmpty() || keyOf(httpUrl.toString()) != bucket) return false
            // 旧版裸域 Cookie 没有 URL/站点信息，保留其跨子域兼容行为。
            sameSite = true
        } else {
            if (!domainMatches(httpUrl.host, cookie.domain, cookie.hostOnly)) return false
            val targetSite = siteKey(httpUrl)
            val topSite = context.topLevelSite?.let(::normalizeSite) ?: targetSite
            if (cookie.partitioned && cookie.partitionKey != topSite) return false
            sameSite = targetSite == topSite
        }
        if (!sameSite) {
            when (cookie.sameSite) {
                CookieSameSite.STRICT -> return false
                CookieSameSite.LAX, CookieSameSite.UNSPECIFIED -> {
                    if (!context.isTopLevelNavigation ||
                        context.method.uppercase(Locale.ROOT) !in SAFE_NAVIGATION_METHODS
                    ) {
                        return false
                    }
                }
                CookieSameSite.NONE -> if (!cookie.secure) return false
            }
        }
        return true
    }

    private fun pathMatches(cookiePath: String, requestPath: String): Boolean {
        if (requestPath == cookiePath) return true
        if (!requestPath.startsWith(cookiePath)) return false
        return cookiePath.endsWith('/') ||
            requestPath.getOrNull(cookiePath.length) == '/'
    }

    private fun domainMatches(host: String, domain: String, hostOnly: Boolean): Boolean {
        val normalizedHost = host.lowercase(Locale.ROOT).trimEnd('.')
        val normalizedDomain = domain.lowercase(Locale.ROOT).trimStart('.')
        if (normalizedHost == normalizedDomain) return true
        if (hostOnly || isIpLiteral(normalizedHost) || isIpLiteral(normalizedDomain)) {
            return false
        }
        return normalizedHost.endsWith(".$normalizedDomain")
    }

    private fun siteKey(url: HttpUrl): String =
        "${url.scheme.lowercase(Locale.ROOT)}://${siteHost(url.host)}"

    private fun normalizeSite(raw: String): String {
        val value = raw.trim()
        value.toHttpUrlOrNull()?.let { return siteKey(it) }
        val schemeSeparator = value.indexOf("://")
        val scheme = if (schemeSeparator >= 0) {
            value.substring(0, schemeSeparator).lowercase(Locale.ROOT)
        } else {
            null
        }
        val hostPart = (if (schemeSeparator >= 0) {
            value.substring(schemeSeparator + 3)
        } else {
            value
        }).substringBefore('/').substringBefore('?').substringBefore('#')
            .substringBefore(':')
        val normalizedHost = siteHost(hostPart)
        return if (scheme == null) "//$normalizedHost" else "$scheme://$normalizedHost"
    }

    private fun siteHost(rawHost: String): String {
        val host = rawHost.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (host.isEmpty() || isIpLiteral(host) || host == "localhost" || !host.contains('.')) {
            return host
        }
        val labels = host.split('.')
        val suffix = labels.takeLast(2).joinToString(".")
        return if (labels.size >= 3 && suffix in MULTI_LABEL_SUFFIXES) {
            labels.takeLast(3).joinToString(".")
        } else {
            suffix
        }
    }

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || IPV4_PATTERN.matches(host)

    private fun parseSameSite(header: String): CookieSameSite {
        val raw = header.substringAfter(';', "")
            .split(';')
            .map { it.trim() }
            .lastOrNull { it.substringBefore('=').equals("samesite", ignoreCase = true) }
            ?.substringAfter('=', "")
            ?.trim()
            ?.lowercase(Locale.ROOT)
        return when (raw) {
            "strict" -> CookieSameSite.STRICT
            "lax" -> CookieSameSite.LAX
            "none" -> CookieSameSite.NONE
            else -> CookieSameSite.UNSPECIFIED
        }
    }

    /**
     * RFC6265bis Cookie Prefixes。Chrome 对前缀名做 ASCII 大小写不敏感匹配，
     * `__Host-Http-` 同时以 `__Host-` 开头，所以必须先匹配更具体的前缀。
     */
    private fun prefixAllows(
        cookie: Cookie,
        secureOrigin: Boolean,
        attributes: Map<String, String>
    ): Boolean {
        val secureOriginAndFlag = secureOrigin && cookie.secure
        val hostOnlyRootPath = cookie.hostOnly && attributes["path"] == "/"
        return when {
            cookie.name.startsWith("__Host-Http-", ignoreCase = true) ->
                secureOriginAndFlag && cookie.httpOnly && hostOnlyRootPath
            cookie.name.startsWith("__Http-", ignoreCase = true) ->
                secureOriginAndFlag && cookie.httpOnly
            cookie.name.startsWith("__Host-", ignoreCase = true) ->
                secureOriginAndFlag && hostOnlyRootPath
            cookie.name.startsWith("__Secure-", ignoreCase = true) ->
                secureOriginAndFlag
            else -> true
        }
    }

    private fun cookiePairByteSize(cookie: Cookie): Int =
        cookie.name.toByteArray(Charsets.UTF_8).size +
            cookie.value.toByteArray(Charsets.UTF_8).size

    /**
     * Secure Contexts 与 Chrome 把 localhost / *.localhost 和回环地址视为可信源，
     * 即使使用 HTTP 也可写入并回送 Secure Cookie；普通 HTTP 主机必须拒绝。
     */
    private fun isSecureOrigin(httpUrl: HttpUrl): Boolean =
        httpUrl.isHttps || isLoopbackHost(httpUrl.host)

    private fun isLoopbackHost(rawHost: String): Boolean {
        val host = rawHost.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .trimEnd('.')
            .lowercase(Locale.ROOT)
        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host == "::1" || host == "0:0:0:0:0:0:0:1") return true
        val labels = host.split('.')
        if (labels.size != 4 || labels[0] != "127") return false
        return labels.all { label ->
            label.isNotEmpty() &&
                label.all { it in '0'..'9' } &&
                label.toIntOrNull() in 0..255
        }
    }

    private fun parseSetCookieAttributes(header: String): Map<String, String> {
        val attributes = LinkedHashMap<String, String>()
        val parts = header.split(';')
        for (index in 1 until parts.size) {
            val part = parts[index].trim()
            if (part.isEmpty()) continue
            val separator = part.indexOf('=')
            val name = (if (separator >= 0) part.substring(0, separator) else part)
                .trim()
                .lowercase(Locale.ROOT)
            if (name.isEmpty()) continue
            val value = if (separator >= 0) part.substring(separator + 1).trim() else ""
            attributes[name] = value
        }
        return attributes
    }

    override fun setCookie(url: String, cookie: String?) {
        val bucket = keyOf(url)
        if (bucket.isEmpty()) return
        if (cookie.isNullOrBlank()) {
            withBucketLock(bucket) {
                persistCookiesLocked(bucket, emptyList())
            }
            return
        }
        writePlainCookies(url, cookie, replaceAll = true)
    }

    override fun replaceCookie(url: String, cookie: String) {
        if (url.isBlank() || cookie.isBlank()) {
            return
        }
        writePlainCookies(url, cookie, replaceAll = false)
    }

    private fun writePlainCookies(urlOrKey: String, cookieHeader: String, replaceAll: Boolean) {
        val bucket = keyOf(urlOrKey)
        if (bucket.isEmpty()) return
        val domain = if (urlOrKey.startsWith("http://", true) ||
            urlOrKey.startsWith("https://", true)
        ) {
            bucket
        } else {
            bucket.removeSuffix("_cookieJar")
        }.lowercase(Locale.ROOT)
        val entries = cookieToMap(cookieHeader)
        withBucketLock(bucket) {
            val cookies = loadActiveCookiesLocked(bucket)
            if (replaceAll) {
                cookies.clear()
            } else {
                val incomingNames = entries.keys
                cookies.removeAll { it.name in incomingNames }
            }
            entries.forEach { (name, value) ->
                cookies.add(
                    StoredCookie(
                        name = name,
                        value = value,
                        domain = domain,
                        path = "/",
                        hostOnly = false,
                        secure = false,
                        httpOnly = false,
                        persistent = false,
                        expiresAt = 0L,
                        sameSite = CookieSameSite.UNSPECIFIED,
                        bucketScoped = true
                    )
                )
            }
            persistCookiesLocked(bucket, cookies)
        }
    }

    override fun getCookie(url: String): String {
        val bucket = keyOf(url)
        if (bucket.isEmpty()) {
            return ""
        }
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
            return getCookieHeader(
                bucket,
                url,
                CookieRequestContext(
                    topLevelSite = url,
                    isTopLevelNavigation = true,
                    method = "GET"
                )
            )
        }
        return withBucketLock(bucket) {
            loadActiveCookiesLocked(bucket)
        }.sortedWith(compareByDescending<StoredCookie> { it.path.length })
            .joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun getKey(url: String, key: String): String {
        val cookie = getCookie(url)
        val cookieMap = cookieToMap(cookie)
        return cookieMap[key] ?: ""
    }

    override fun removeCookie(url: String) {
        val bucket = keyOf(url)
        if (bucket.isEmpty()) {
            return
        }
        withBucketLock(bucket) {
            persistCookiesLocked(bucket, emptyList())
        }
    }

    override fun cookieToMap(cookie: String): MutableMap<String, String> {
        val cookieMap = LinkedHashMap<String, String>()
        if (cookie.isBlank()) {
            return cookieMap
        }
        cookie.split(';').forEach { part ->
            val pair = part.trim()
            val separator = pair.indexOf('=')
            if (separator <= 0) return@forEach
            val key = pair.substring(0, separator).trim()
            val value = pair.substring(separator + 1).trim()
            if (key.isEmpty() || value.isEmpty() || value == "null") {
                return@forEach
            }
            cookieMap[key] = value
        }
        return cookieMap
    }

    override fun mapToCookie(cookieMap: Map<String, String>?): String? {
        if (cookieMap == null || cookieMap.isEmpty()) {
            return null
        }
        val builder = StringBuilder()
        for (key in cookieMap.keys) {
            val value = cookieMap[key]
            if (value != null && !value.isBlank()) {
                builder.append(key).append("=").append(value).append(";")
            }
        }
        return builder.deleteCharAt(builder.lastIndexOf(";")).toString()
    }

    fun clear() {
        cacheInstance.clear()
        revisionCounter(userNameSpace).incrementAndGet()
    }

    companion object {
        private const val STRUCTURED_KEY_PREFIX = "__cookie_store_v2__::"
        private const val MAX_COOKIE_PAIR_BYTES = 4096
        private const val MAX_PERSISTENT_COOKIE_LIFETIME_MS = 400L * 24 * 60 * 60 * 1000
        private const val MAX_PERSISTENT_COOKIE_LIFETIME_SECONDS = 400L * 24 * 60 * 60
        private const val MAX_COOKIES_PER_DOMAIN = 180
        private const val COOKIES_AFTER_PURGE = 150
        private val MAX_AGE_PATTERN = Regex("^[+-]?\\d+$")
        private val bucketLocks = ConcurrentHashMap<String, Any>()
        private val namespaceRevisions = ConcurrentHashMap<String, AtomicLong>()

        private fun revisionCounter(userNameSpace: String): AtomicLong =
            namespaceRevisions.computeIfAbsent(userNameSpace) { AtomicLong() }

        fun revisionOf(userNameSpace: String): Long = revisionCounter(userNameSpace).get()

        private val SAFE_NAVIGATION_METHODS = setOf("GET", "HEAD")
        private val IPV4_PATTERN = Regex(
            "^(([0-9]|[1-9][0-9]|1[0-9]{2}|2[0-4][0-9]|25[0-5])\\.){3}" +
                "([0-9]|[1-9][0-9]|1[0-9]{2}|2[0-4][0-9]|25[0-5])$"
        )
        private val MULTI_LABEL_SUFFIXES = setOf(
            "co.uk", "org.uk", "gov.uk", "ac.uk",
            "com.cn", "net.cn", "org.cn", "gov.cn",
            "com.au", "net.au", "org.au",
            "co.jp", "ne.jp", "or.jp"
        )
        private val COOKIE_ATTRIBUTE_NAMES = setOf(
            "path", "domain", "expires", "max-age", "secure",
            "httponly", "samesite", "priority", "partitioned"
        )
    }
}
