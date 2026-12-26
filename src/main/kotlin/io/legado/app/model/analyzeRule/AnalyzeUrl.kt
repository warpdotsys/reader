package io.legado.app.model.analyzeRule

import com.script.SimpleBindings
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.CacheManager
import io.legado.app.help.JsExtensions
import io.legado.app.help.SharedJsLibrary
import io.legado.app.help.http.BrowserCookieJar
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.RequestMethod
import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.get
import io.legado.app.help.http.getProxyClient
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.http.postForm
import io.legado.app.help.http.postJson
import io.legado.app.help.http.postMultipart
import io.legado.app.model.DebugLog
import io.legado.app.utils.DataUriUtils
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.isJson
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import io.legado.app.utils.isXml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import mu.KotlinLogging
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import kotlin.coroutines.coroutineContext

private val rateLimitLogger = KotlinLogging.logger("ReaderConcurrentRateLimit")

/**
 * 一次网络请求的完整描述：把书源里的 url 规则（含 js、`{{}}`、`<页码>`、`,{...}` 选项）
 * 解析成真正的 url / 请求头 / 请求体，并持有对应的 okhttp 调用与并发率控制。
 */
class AnalyzeUrl(
    val mUrl: String,
    val key: String? = null,
    val page: Int? = null,
    val speakText: String? = null,
    val speakSpeed: Int? = null,
    var baseUrl: String = "",
    override val source: BaseSource? = null,
    private val ruleData: RuleDataInterface? = null,
    private val chapter: BookChapter? = null,
    headerMapF: Map<String, String>? = null,
    var debugLog: DebugLog? = null,
    private val userNameSpaceOverride: String? = null
) : JsExtensions {

    override val logger: DebugLog?
        get() = debugLog

    var ruleUrl: String = ""
        private set
    var url: String = ""
        private set
    var body: String? = null
        private set
    var type: String? = null
        private set
    val headerMap = HashMap<String, String>()
    private var urlNoQuery: String = ""
    private var queryStr: String? = null
    private val fieldMap = ArrayList<Pair<String, String>>()
    private var charset: String? = null
    private var method: RequestMethod = RequestMethod.GET
    private var proxy: String? = null
    private var retry: Int = 0
    private var useWebView: Boolean = false
    private var webJs: String? = null
    private var bodyJs: String? = null
    private var dnsIp: String? = null
    private val enabledCookieJar: Boolean = source?.enabledCookieJar ?: false
    private var customCookieHeader: String? = null

    var serverID: Long? = null
        private set
    var origin: String? = null
        private set
    var webViewDelayTime: Long = 0
        private set

    init {
        if (!mUrl.isDataUrl()) {
            val urlMatcher = paramPattern.matcher(baseUrl)
            if (urlMatcher.find()) {
                baseUrl = baseUrl.substring(0, urlMatcher.start())
            }
            (headerMapF ?: source?.getHeaderMap(true))?.let {
                headerMap.putAll(it)
                if (it.containsKey("proxy")) {
                    proxy = it["proxy"]
                    headerMap.remove("proxy")
                }
            }
            initUrl()
        }
    }

    override val userNameSpace: String
        get() = userNameSpaceOverride ?: ruleData?.getUserNameSpace() ?: "unknow"

    fun initUrl() {
        ruleUrl = mUrl
        analyzeJs()
        replaceKeyPageJs()
        analyzeUrl()
    }

    private fun analyzeJs() {
        var start = 0
        val sourceUrl = ruleUrl
        val jsMatcher = AppPattern.JS_PATTERN.matcher(sourceUrl)
        var result = sourceUrl
        while (jsMatcher.find()) {
            if (jsMatcher.start() > start) {
                val literal = sourceUrl.substring(start, jsMatcher.start()).trim { it <= ' ' }
                if (literal.isNotEmpty()) {
                    result = literal.replace("@result", result)
                }
            }
            val js = jsMatcher.group(2) ?: jsMatcher.group(1)
            val jsResult = evalJS(js, result)
            if (jsResult == null) {
                throw IllegalArgumentException(
                    "这条 @js 规则没有返回值：" + js.take(60) + "（脚本要 return 一个字符串）"
                )
            }
            result = jsResult.toString()
            start = jsMatcher.end()
        }
        if (sourceUrl.length > start) {
            val tail = sourceUrl.substring(start).trim { it <= ' ' }
            if (tail.isNotEmpty()) {
                result = tail.replace("@result", result)
            }
        }
        ruleUrl = result
    }
    private fun replaceKeyPageJs() {
        if (ruleUrl.contains("{{") && ruleUrl.contains("}}")) {
            val analyze = RuleAnalyzer(ruleUrl)
            val url = analyze.innerRule("{{", "}}") {
                val jsEval = evalJS(it) ?: ""
                when {
                    jsEval is String -> jsEval
                    jsEval is Double && jsEval % 1.0 == 0.0 -> String.format("%.0f", jsEval)
                    else -> jsEval.toString()
                }
            }
            if (url.length > 0) {
                ruleUrl = url
            }
        }
        page?.let {
            val matcher = pagePattern.matcher(ruleUrl)
            while (matcher.find()) {
                val pages = matcher.group(1)!!.split(",")
                ruleUrl = if (page < pages.size) {
                    ruleUrl.replace(matcher.group(), pages[page - 1].trim { it <= ' ' })
                } else {
                    ruleUrl.replace(matcher.group(), pages.last().trim { it <= ' ' })
                }
            }
        }
    }

    private fun analyzeUrl() {
        val urlMatcher = paramPattern.matcher(ruleUrl)
        val urlNoOption = if (urlMatcher.find()) {
            ruleUrl.substring(0, urlMatcher.start())
        } else {
            ruleUrl
        }
        url = NetworkUtils.getAbsoluteURL(baseUrl, urlNoOption)
        NetworkUtils.getBaseUrl(url)?.let { baseUrl = it }
        if (urlNoOption.length != ruleUrl.length) {
            val option = GSON.fromJsonObject<UrlOption>(ruleUrl.substring(urlMatcher.end())).getOrNull()
            if (option != null) {
                option.getMethod()?.let {
                    when {
                        it.equals("POST", true) -> method = RequestMethod.POST
                        it.equals("HEAD", true) -> method = RequestMethod.HEAD
                        else -> Unit
                    }
                }
                option.getHeaderMap()?.let { headers ->
                    headers.forEach { entry ->
                        headerMap[entry.key.toString()] = entry.value.toString()
                    }
                }
                option.getBody()?.let { body = it }
                type = option.getType()
                charset = option.getCharset()
                retry = option.getRetry()
                useWebView = option.useWebView()
                webJs = option.getWebJs()
                bodyJs = option.getBodyJs()
                dnsIp = option.getDnsIp()
                origin = option.getOrigin()
                serverID = option.getServerID()
                webViewDelayTime = (option.getWebViewDelayTime() ?: 0L).coerceAtLeast(0L)
                option.getJs()?.let { js ->
                    evalJS(js, url)?.toString()?.let { url = it }
                }
            }
        }
        if (headerMap["User-Agent"] == null) {
            headerMap["User-Agent"] = AppConst.userAgent
        }
        customCookieHeader = headerMap.entries
            .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
            ?.value
        headerMap.entries.removeIf { it.key.equals("Cookie", ignoreCase = true) }
        urlNoQuery = url
        when (method) {
            RequestMethod.GET, RequestMethod.HEAD -> {
                val pos = url.indexOf('?')
                if (pos != -1) {
                    analyzeFields(url.substring(pos + 1))
                    urlNoQuery = url.substring(0, pos)
                }
            }
            RequestMethod.POST -> {
                body?.let {
                    if (it.isJson() || it.isXml()) return@let
                    if (!headerMap["Content-Type"].isNullOrEmpty()) return@let
                    analyzeFields(it)
                }
            }
        }
    }

    private fun analyzeFields(fieldsTxt: String) {
        queryStr = fieldsTxt
        val preserveEncoded = method != RequestMethod.POST || charset.isNullOrEmpty()
        for (field in fieldsTxt.split("&")) {
            if (field.isBlank()) continue
            val separator = field.indexOf('=')
            val key = if (separator >= 0) field.substring(0, separator) else field
            val value = if (separator >= 0) field.substring(separator + 1) else ""
            if (key.isNotEmpty()) {
                fieldMap.add(
                    encodeField(key, preserveEncoded) to encodeField(value, preserveEncoded)
                )
            }
        }
    }

    private fun encodeField(value: String, preserveEncoded: Boolean): String {
        if (charset == "escape") {
            return EncoderUtils.escape(value)
        }
        if (preserveEncoded && NetworkUtils.hasUrlEncoded(value)) {
            return value
        }
        return URLEncoder.encode(value, charset ?: "UTF-8")
    }

    fun evalJS(jsStr: String, result: Any? = null): Any? {
        val bindings = SimpleBindings()
        bindings["java"] = this
        bindings["baseUrl"] = baseUrl
        bindings["cookie"] = CookieStore(userNameSpace)
        bindings["cache"] = CacheManager(userNameSpace)
        bindings["page"] = page
        bindings["key"] = key
        bindings["speakText"] = speakText
        bindings["speakSpeed"] = speakSpeed
        bindings["book"] = ruleData as? Book
        bindings["source"] = source
        bindings["result"] = result
        /*
         * 走 SafeScriptEngine 而不是内置引擎。
         *
         * 内置引擎的黑名单只有 Runtime / File / AccessController 三条，
         * 实测一条普通书源规则就能读 /etc/passwd、能起进程。详见 SafeScriptEngine 的注释。
         */
        val libraries = runCatching {
            SharedJsLibrary.resolve(source?.jsLib, userNameSpace)
        }.getOrElse { error ->
            debugLog?.log(source?.key ?: "", "URL JS jsLib 加载失败：${error.localizedMessage}")
            return null
        }
        return io.legado.app.help.SafeScriptEngine.eval(jsStr, bindings, libraries)
    }

    fun put(key: String, value: String): String {
        chapter?.putVariable(key, value)
            ?: ruleData?.putVariable(key, value)
        return value
    }

    fun get(key: String): String {
        if (key == "bookName") {
            (ruleData as? Book)?.let { return it.name }
        } else if (key == "title") {
            chapter?.let { return it.title }
        }
        chapter?.getVariable(key)?.let { return it }
        return ruleData?.getVariable(key) ?: ""
    }

    private suspend fun fetchStart(): ConcurrentRecord? {
        val source = source ?: return null
        val concurrentRate = source.concurrentRate?.trim()
        if (concurrentRate.isNullOrEmpty() || concurrentRate == "0") {
            return null
        }
        val rateIndex = concurrentRate.indexOf("/")
        val accessLimit = if (rateIndex > 0) {
            concurrentRate.substring(0, rateIndex).trim().toIntOrNull()
        } else {
            1
        }
        val interval = if (rateIndex > 0) {
            concurrentRate.substring(rateIndex + 1).trim().toLongOrNull()
        } else {
            concurrentRate.toLongOrNull()
        }
        if (accessLimit == null || accessLimit <= 0 || interval == null || interval <= 0) return null

        val rateKey = userNameSpace + "\u0000" + source.key
        val rateLimit = RateLimit(rateIndex > 0, accessLimit, interval)
        coroutineContext.ensureActive()
        while (true) {
            val fetchRecord = concurrentRecordMap[rateKey]
                ?: concurrentRecordMap.computeIfAbsent(rateKey) {
                    loadConcurrentRecord(rateKey, rateLimit)
                        ?: ConcurrentRecord(
                            concurrent = rateLimit.windowed,
                            time = System.currentTimeMillis(),
                            frequency = 0,
                            accessLimit = rateLimit.accessLimit,
                            interval = rateLimit.interval
                        )
                }

            var waitTime = 0L
            var acquired = false
            synchronized(fetchRecord) {
                val now = System.currentTimeMillis()
                if (
                    fetchRecord.concurrent != rateLimit.windowed ||
                    fetchRecord.accessLimit != rateLimit.accessLimit ||
                    fetchRecord.interval != rateLimit.interval ||
                    fetchRecord.time <= 0 ||
                    fetchRecord.time > now
                ) {
                    fetchRecord.concurrent = rateLimit.windowed
                    fetchRecord.time = now
                    fetchRecord.frequency = 0
                    fetchRecord.accessLimit = rateLimit.accessLimit
                    fetchRecord.interval = rateLimit.interval
                }
                val nextTime = rateDeadline(fetchRecord.time, fetchRecord.interval)
                when {
                    fetchRecord.concurrent -> {
                        if (now >= nextTime) {
                            fetchRecord.time = now
                            fetchRecord.frequency = 0
                        }
                        if (fetchRecord.frequency < fetchRecord.accessLimit) {
                            fetchRecord.frequency += 1
                            acquired = true
                            persistConcurrentRecord(rateKey, fetchRecord)
                        } else {
                            waitTime = (nextTime - now).coerceAtLeast(1L)
                        }
                    }
                    fetchRecord.frequency > 0 -> {
                        waitTime = fetchRecord.interval.coerceAtLeast(1L)
                    }
                    now >= nextTime -> {
                        fetchRecord.time = now
                        fetchRecord.frequency = 1
                        acquired = true
                        persistConcurrentRecord(rateKey, fetchRecord)
                    }
                    else -> {
                        waitTime = (nextTime - now).coerceAtLeast(1L)
                    }
                }
            }
            if (acquired) return fetchRecord
            coroutineContext.ensureActive()
            delay(waitTime.coerceAtLeast(1L))
        }
    }

    private fun fetchEnd(concurrentRecord: ConcurrentRecord?) {
        if (concurrentRecord != null && !concurrentRecord.concurrent) {
            // 普通间隔只需要在内存释放占用标记；磁盘中的开始时间已经足够。
            // 进程重启后 [loadConcurrentRecord] 会把不再存在的旧占用清零，
            // 同时继续遵守从该开始时间起算的最小间隔，省去每次请求的二次写盘。
            synchronized(concurrentRecord) {
                if (concurrentRecord.frequency > 0) {
                    concurrentRecord.frequency = concurrentRecord.frequency - 1
                }
            }
        }
    }

    private data class RateLimit(
        val windowed: Boolean,
        val accessLimit: Int,
        val interval: Long
    )

    private data class PersistedConcurrentRecord(
        val version: Int = 0,
        val concurrent: Boolean = false,
        val time: Long = 0,
        val frequency: Int = 0,
        val accessLimit: Int = 0,
        val interval: Long = 0
    )

    private fun loadConcurrentRecord(
        rateKey: String,
        rateLimit: RateLimit
    ): ConcurrentRecord? {
        val file = concurrentRecordFile(rateKey)
        if (!file.isFile) return null
        return try {
            val saved = GSON.fromJson(
                file.readText(Charsets.UTF_8),
                PersistedConcurrentRecord::class.java
            ) ?: return null
            val valid = saved.version == 1 &&
                saved.time > 0 &&
                saved.frequency >= 0 &&
                saved.accessLimit > 0 &&
                saved.interval > 0 &&
                saved.concurrent == rateLimit.windowed &&
                saved.accessLimit == rateLimit.accessLimit &&
                saved.interval == rateLimit.interval
            if (!valid) return null
            val now = System.currentTimeMillis()
            if (saved.time > now) return null
            val nextTime = rateDeadline(saved.time, saved.interval)
            if (now >= nextTime) {
                runCatching { Files.deleteIfExists(file.toPath()) }
                return null
            }
            ConcurrentRecord(
                concurrent = saved.concurrent,
                time = saved.time,
                // 重启前正在执行的普通间隔请求已经不存在，不能把旧进程的
                // “占用中”标记带到新进程里。
                frequency = if (saved.concurrent) saved.frequency else 0,
                accessLimit = saved.accessLimit,
                interval = saved.interval
            )
        } catch (e: Exception) {
            rateLimitLogger.warn(e) { "读取并发限流状态失败: ${file.name}" }
            null
        }
    }

    private fun persistConcurrentRecord(rateKey: String, record: ConcurrentRecord) {
        val file = concurrentRecordFile(rateKey)
        var temp: java.nio.file.Path? = null
        try {
            val directory = file.parentFile
            Files.createDirectories(directory.toPath())
            val json = GSON.toJson(
                PersistedConcurrentRecord(
                    version = 1,
                    concurrent = record.concurrent,
                    time = record.time,
                    frequency = record.frequency,
                    accessLimit = record.accessLimit,
                    interval = record.interval
                )
            )
            temp = Files.createTempFile(directory.toPath(), "rate-", ".tmp")
            Files.write(temp, json.toByteArray(Charsets.UTF_8))
            try {
                Files.move(
                    temp,
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: IOException) {
                Files.move(
                    temp,
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (e: Exception) {
            // 限流状态只用于跨重启延续；磁盘只读或满盘不能把正常阅读请求拖垮。
            rateLimitLogger.warn(e) { "保存并发限流状态失败: ${file.name}" }
        } finally {
            if (temp != null) {
                runCatching { Files.deleteIfExists(temp) }
            }
        }
    }

    private fun concurrentRecordFile(rateKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(rateKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte ->
                (byte.toInt() and 0xff).toString(16).padStart(2, '0')
            }
        val directory = ReaderAdapterHelper.getAdapter()
            .getWorkDir("storage", "cache", "rateLimit")
        return File(directory, "$digest.json")
    }

    private fun rateDeadline(time: Long, interval: Long): Long =
        if (time > Long.MAX_VALUE - interval) Long.MAX_VALUE else time + interval

    suspend fun getStrResponseAwait(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true,
        isTest: Boolean = false
    ): StrResponse {
        if (type != null) {
            val url = url
            val startedAt = System.nanoTime()
            return try {
                val bytes = getByteArrayAwait()
                StrResponse(url, StringUtils.byteToHexString(bytes)).apply {
                    putCallTime(elapsedMillisSince(startedAt))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTest) throw e
                testErrorResponse(e)
            }
        }
        val concurrentRecord = fetchStart()
        try {
            return executeStrRequest(jsStr, sourceRegex, useWebView, isTest)
        } finally {
            fetchEnd(concurrentRecord)
        }
    }

    private suspend fun executeStrRequest(
        jsStr: String?,
        sourceRegex: String?,
        useWebView: Boolean,
        isTest: Boolean
    ): StrResponse {
        val startedAt = System.nanoTime()
        try {
            val strResponse: StrResponse
            if (this.useWebView && useWebView && method != RequestMethod.HEAD) {
                applyCookieHeaderForWebView()
                val remoteRequest = RemoteWebviewRequest(
                    url = if (method == RequestMethod.POST) urlNoQuery else url,
                    tag = source?.key,
                    headerMap = headerMap,
                    sourceRegex = sourceRegex,
                    javaScript = webJs ?: jsStr,
                    post = method == RequestMethod.POST,
                    body = body.takeIf { method == RequestMethod.POST },
                    userNameSpace = userNameSpace,
                    debugLog = debugLog,
                    delayTime = webViewDelayTime
                )
                strResponse = ReaderAdapterHelper.getAdapter()
                    .getStrResponseByRemoteWebview(remoteRequest)
                    ?: throw IllegalStateException("WebView 适配器未返回响应")
            } else {
                val cookieJar = createBrowserCookieJar(method, urlNoQuery.ifBlank { url })
                val httpResponse = getClient().newCallStrResponse(retry, cookieJar) {
                    addHeaders(headerMap)
                    when (method) {
                        RequestMethod.POST -> {
                            url(urlNoQuery)
                            val contentType = headerMap["Content-Type"]
                            val body = body
                            if (fieldMap.isEmpty()) {
                                if (body.isNullOrBlank()) {
                                    postForm(fieldMap, true)
                                } else if (!contentType.isNullOrBlank()) {
                                    post(body.toRequestBody(contentType.toMediaType()))
                                } else {
                                    postJson(body)
                                }
                            } else {
                                postForm(fieldMap, true)
                            }
                        }
                        RequestMethod.HEAD -> {
                            url(urlNoQuery)
                            head()
                        }
                        else -> get(urlNoQuery, fieldMap, true)
                    }
                }
                val js = bodyJs?.takeIf { it.isNotBlank() }
                strResponse = if (js == null) {
                    httpResponse
                } else {
                    val transformed = evalJS(js, httpResponse.body)?.toString() ?: ""
                    StrResponse(httpResponse.raw, transformed)
                }
            }
            strResponse.putCallTime(elapsedMillisSince(startedAt))
            return strResponse
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTest) throw e
            return testErrorResponse(e)
        }
    }

    private fun testErrorResponse(error: Exception): StrResponse =
        StrResponse(url, error.message).apply {
            putCallTime(StrResponse.classifyFailure(error))
        }

    private fun elapsedMillisSince(startedAt: Long): Int {
        val elapsed = (System.nanoTime() - startedAt) / 1_000_000L
        return elapsed.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    fun saveCookieJar(response: okhttp3.Response) {
        val chain = generateSequence(response) { it.priorResponse }.toList().asReversed()
        val cookieStore = CookieStore(userNameSpace)
        for (hop in chain) {
            val headers = hop.headers("Set-Cookie")
            if (headers.isEmpty()) continue
            val requestUrl = hop.request.url.toString()
            val domain = NetworkUtils.getSubDomain(requestUrl)
            headers.forEach { header ->
                cookieStore.saveSetCookie("${domain}_cookieJar", requestUrl, header)
            }
        }
    }

    @JvmOverloads
    fun getStrResponse(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true,
        isTest: Boolean = false
    ): StrResponse = runBlocking {
        getStrResponseAwait(jsStr, sourceRegex, useWebView, isTest)
    }

    suspend fun getResponseAwait(): okhttp3.Response {
        val concurrentRecord = fetchStart()
        try {
            val cookieJar = createBrowserCookieJar(method, urlNoQuery.ifBlank { url })
            return getClient().newCallResponse(retry, cookieJar) {
                addHeaders(headerMap)
                when (method) {
                    RequestMethod.POST -> {
                        url(urlNoQuery)
                        val contentType = headerMap["Content-Type"]
                        val body = body
                        if (fieldMap.isEmpty()) {
                            if (body.isNullOrBlank()) {
                                postForm(fieldMap, true)
                            } else if (!contentType.isNullOrBlank()) {
                                post(body.toRequestBody(contentType.toMediaType()))
                            } else {
                                postJson(body)
                            }
                        } else {
                            postForm(fieldMap, true)
                        }
                    }
                    RequestMethod.HEAD -> {
                        url(urlNoQuery)
                        head()
                    }
                    else -> get(urlNoQuery, fieldMap, true)
                }
            }
        } finally {
            fetchEnd(concurrentRecord)
        }
    }

    fun getResponse(): okhttp3.Response = runBlocking {
        getResponseAwait()
    }

    suspend fun getByteArrayAwait(): ByteArray {
        val concurrentRecord = fetchStart()
        try {
            val rawDataUri = when {
                DataUriUtils.isDataUri(mUrl) -> mUrl
                DataUriUtils.isDataUri(urlNoQuery) -> urlNoQuery
                else -> null
            }
            if (rawDataUri != null) {
                return DataUriUtils.decode(rawDataUri)
                    ?: throw IllegalArgumentException("无法解析 data URI")
            }
            val cookieJar = createBrowserCookieJar(method, urlNoQuery.ifBlank { url })
            return getClient().newCallResponseBody(retry, cookieJar) {
                addHeaders(headerMap)
                when (method) {
                    RequestMethod.POST -> {
                        url(urlNoQuery)
                        val contentType = headerMap["Content-Type"]
                        val body = body
                        if (fieldMap.isEmpty()) {
                            if (body.isNullOrBlank()) {
                                postForm(fieldMap, true)
                            } else if (!contentType.isNullOrBlank()) {
                                post(body.toRequestBody(contentType.toMediaType()))
                            } else {
                                postJson(body)
                            }
                        } else {
                            postForm(fieldMap, true)
                        }
                    }
                    RequestMethod.HEAD -> {
                        url(urlNoQuery)
                        head()
                    }
                    else -> get(urlNoQuery, fieldMap, true)
                }
            }.bytes()
        } finally {
            fetchEnd(concurrentRecord)
        }
    }

    fun getByteArray(): ByteArray = runBlocking {
        getByteArrayAwait()
    }

    suspend fun upload(fileName: String, file: Any, contentType: String): StrResponse {
        val startedAt = System.nanoTime()
        val cookieJar = createBrowserCookieJar(method, urlNoQuery.ifBlank { url })
        return getClient().newCallStrResponse(retry, cookieJar) {
            url(urlNoQuery)
            val bodyMap = GSON.fromJsonObject<HashMap<String, Any>>(body).getOrNull()!!
            bodyMap.forEach { (k, v) ->
                if (v.toString() == "fileRequest") {
                    bodyMap[k] = mapOf(
                        "fileName" to fileName,
                        "file" to file,
                        "contentType" to contentType
                    )
                }
            }
            postMultipart(type, bodyMap)
        }.also {
            it.putCallTime(elapsedMillisSince(startedAt))
        }
    }

    /**
     * 供 `loginCheckJs` 在网络异常分支检查统一错误响应的等价入口。
     * 保留上游 OkHttp 500 + 异常栈正文契约；错误响应本身不会替代原始异常，
     * 只有脚本显式返回非 500 的 [StrResponse] 才视为恢复成功。
     */
    fun getErrResponse(e: Throwable): Response {
        val stackTrace = e.stackTraceToString().ifBlank { e.toString() }
        val request = runCatching {
            Request.Builder().url(url).build()
        }.getOrElse {
            Request.Builder().url("http://localhost/").build()
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(500)
            .message(e.message ?: "Error Response")
            .body(stackTrace.toResponseBody(null))
            .build()
    }

    fun getErrStrResponse(e: Throwable): StrResponse {
        return StrResponse(getErrResponse(e), e.stackTraceToString()).apply {
            putCallTime(StrResponse.classifyFailure(e))
        }
    }

    private fun setCookie(tag: String?) {
        val domain = NetworkUtils.getSubDomain(tag ?: url)
        if (domain.isEmpty()) {
            return
        }
        val cookieStore = CookieStore(userNameSpace)
        if (enabledCookieJar) {
            val key = "${domain}_cookieJar"
            cookieStore.getCookie(key)?.let {
                cookieStore.replaceCookie(domain, it)
            }
        }
        val cookie = cookieStore.getCookie(domain)
        if (cookie.isNotEmpty()) {
            val cookieMap = cookieStore.cookieToMap(cookie)
            val customCookieMap = cookieStore.cookieToMap(headerMap["Cookie"] ?: "")
            cookieMap.putAll(customCookieMap)
            val newCookie = cookieStore.mapToCookie(cookieMap)
            newCookie?.let {
                headerMap["Cookie"] = it
            }
        }
    }

    /**
     * 把当前分析的 URL、书源命名空间、显式 Cookie 头和可选 CookieJar 组装成
     * 浏览器式请求策略。OkHttp 会在每次 302 跳转前重新调用它，因此中间响应
     * 写入的 Cookie 能立即用于下一跳。
     */
    private fun createBrowserCookieJar(
        requestMethod: RequestMethod,
        requestUrl: String
    ): BrowserCookieJar {
        val domain = NetworkUtils.getSubDomain(source?.key ?: requestUrl)
        val cookieStore = CookieStore(userNameSpace)
        return BrowserCookieJar(
            cookieStore = cookieStore,
            jarBucket = if (domain.isEmpty()) requestUrl else "${domain}_cookieJar",
            manualBucket = domain.takeIf { it.isNotEmpty() },
            includeStoredJar = enabledCookieJar,
            fixedCookies = cookieStore.parseFixedCookieHeader(requestUrl, customCookieHeader),
            initialUrl = requestUrl,
            initialMethod = requestMethod.name,
            topLevelNavigation = true
        )
    }

    /**
     * 直通 WebView 时由主进程自行发送请求，不能依赖浏览器 CookieJar；这里把相同
     * 的 Domain/Path/Secure/SameSite 规则结果合成 Cookie 请求头。
     */
    private fun applyCookieHeaderForWebView() {
        val requestUrl = url.toHttpUrlOrNull() ?: return
        val cookies = createBrowserCookieJar(method, requestUrl.toString()).loadStoredForRequest(requestUrl)
        if (cookies.isEmpty()) {
            headerMap.remove("Cookie")
        } else {
            headerMap["Cookie"] = cookies.joinToString("; ") { "${it.name}=${it.value}" }
        }
    }

    private fun getClient(): OkHttpClient {
        val client = getProxyClient(proxy, debugLog)
        val ips = parseDnsIps(dnsIp) ?: return client
        return client.newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = ips
            })
            .build()
    }

    private fun parseDnsIps(value: String?): List<InetAddress>? {
        if (value.isNullOrBlank()) return null
        val result = value.split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .flatMap { host ->
                runCatching { InetAddress.getAllByName(host).asSequence() }
                    .getOrDefault(emptySequence())
            }
            .toList()
        return result.takeIf { it.isNotEmpty() }
    }

    fun getUserAgent(): String {
        return headerMap["User-Agent"] ?: AppConst.userAgent
    }

    fun isPost(): Boolean = method == RequestMethod.POST

    data class UrlOption(
        private var method: String? = null,
        private var charset: String? = null,
        private var headers: Any? = null,
        private var body: Any? = null,
        private var retry: Int? = null,
        private var type: String? = null,
        private var webView: Any? = null,
        private var webJs: String? = null,
        private var js: String? = null,
        private var origin: String? = null,
        private var dnsIp: String? = null,
        private var bodyJs: String? = null,
        private var serverID: Any? = null,
        private var webViewDelayTime: Any? = null
    ) {

        fun getMethod(): String? = method

        fun setMethod(value: String?) {
            method = if (value.isNullOrBlank()) null else value
        }

        fun getCharset(): String? = charset

        fun setCharset(value: String?) {
            charset = if (value.isNullOrBlank()) null else value
        }

        fun setHeaders(value: String?) {
            headers = if (value.isNullOrBlank()) {
                null
            } else {
                GSON.fromJsonObject<Map<String, Any>>(value).getOrNull()
            }
        }

        fun getHeaderMap(): Map<*, *>? {
            return when (val header = headers) {
                is Map<*, *> -> header
                is String -> GSON.fromJsonObject<Map<*, *>>(header).getOrNull()
                else -> null
            }
        }

        fun setBody(value: String?) {
            body = if (value.isNullOrBlank()) {
                null
            } else if (value.isJsonObject()) {
                GSON.fromJsonObject<Map<String, Any>>(value).getOrNull()
            } else if (value.isJsonArray()) {
                GSON.fromJsonArray<Any>(value).getOrNull()
            } else {
                value
            }
        }

        fun getBody(): String? {
            return body?.let {
                if (it is String) it else GSON.toJson(it)
            }
        }

        fun getRetry(): Int = retry ?: 0

        fun setRetry(value: String?) {
            retry = if (value.isNullOrEmpty()) null else value.toIntOrNull()
        }

        fun getType(): String? = type

        fun setType(value: String?) {
            type = if (value.isNullOrBlank()) null else value
        }

        fun useWebView(): Boolean {
            return !(webView == null || webView == "" || webView == false || webView == "false")
        }

        fun useWebView(b: Boolean) {
            webView = if (b) true else null
        }

        fun getWebJs(): String? = webJs

        fun setWebJs(value: String?) {
            webJs = if (value.isNullOrBlank()) null else value
        }

        fun getJs(): String? = js

        fun setJs(value: String?) {
            js = if (value.isNullOrBlank()) null else value
        }

        fun getOrigin(): String? = origin

        fun setOrigin(value: String?) {
            origin = value?.trim()?.takeIf { it.isNotEmpty() }
        }

        fun getDnsIp(): String? = dnsIp

        fun setDnsIp(value: String?) {
            dnsIp = value?.trim()?.takeIf { it.isNotEmpty() }
        }

        fun getBodyJs(): String? = bodyJs

        fun setBodyJs(value: String?) {
            bodyJs = value?.trim()?.takeIf { it.isNotEmpty() }
        }

        fun getServerID(): Long? = serverID.asLongOrNull()

        fun setServerID(value: Any?) {
            serverID = value
        }

        fun getWebViewDelayTime(): Long? = webViewDelayTime.asLongOrNull()

        fun setWebViewDelayTime(value: Any?) {
            webViewDelayTime = value
        }
    }

    data class ConcurrentRecord(
        var concurrent: Boolean,
        var time: Long,
        var frequency: Int,
        var accessLimit: Int = 1,
        var interval: Long = 0
    )

    companion object {
        val paramPattern: Pattern = Pattern.compile("\\s*,\\s*(?=\\{)")
        private val pagePattern = Pattern.compile("<(.*?)>")
        private val concurrentRecordMap = ConcurrentHashMap<String, ConcurrentRecord>()

        /**
         * 供跨进程恢复测试模拟清空内存缓存；真实重启不会调用它。
         */
        internal fun clearConcurrentRateMemoryForTests() {
            concurrentRecordMap.clear()
        }
    }
}

private fun Any?.asLongOrNull(): Long? = when (this) {
    is Number -> toLong()
    is String -> trim().toLongOrNull()
    else -> null
}
