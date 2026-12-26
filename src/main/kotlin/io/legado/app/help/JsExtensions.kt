package io.legado.app.help

import io.legado.app.adapters.MediaPlaybackRequest
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppConst.dateFormat
import io.legado.app.data.entities.BaseSource
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.newCall as newCallExt
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.model.Debug
import io.legado.app.model.DebugLog
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.QueryTTF
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.FileUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.toStringArray
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.ZipUtils
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.msg
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.jsoup.Connection
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.UUID
import java.util.zip.ZipInputStream
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import cn.hutool.crypto.symmetric.AES
import cn.hutool.crypto.symmetric.DESede
import io.legado.app.exception.NoStackTraceException

interface JsExtensions {

    val source: BaseSource?

    val userNameSpace: String

    val logger: DebugLog?

    fun ajax(urlStr: String): String? = runBlocking {
        try {
            val analyzeUrl = AnalyzeUrl(
                urlStr,
                source = source,
                debugLog = logger,
                userNameSpaceOverride = userNameSpace
            )
            analyzeUrl.getStrResponse(urlStr).body
        } catch (e: Exception) {
            e.printOnDebug()
            e.msg
        }
    }

    fun ajaxAll(urlList: Array<String>): Array<StrResponse?> = runBlocking {
        val asyncArray = Array(urlList.size) { index ->
            async(Dispatchers.IO) {
                val url = urlList[index]
                val analyzeUrl = AnalyzeUrl(
                    url,
                    source = source,
                    debugLog = logger,
                    userNameSpaceOverride = userNameSpace
                )
                analyzeUrl.getStrResponse(url)
            }
        }
        val strResponses = arrayOfNulls<StrResponse>(asyncArray.size)
        asyncArray.forEachIndexed { index, deferred ->
            strResponses[index] = deferred.await()
        }
        strResponses
    }

    fun connect(urlStr: String): StrResponse = runBlocking {
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = source,
            debugLog = logger,
            userNameSpaceOverride = userNameSpace
        )
        runCatching {
            analyzeUrl.getStrResponseAwait(useWebView = false)
        }.onFailure {
            it.printOnDebug()
        }.getOrElse {
            StrResponse(analyzeUrl.url, it.localizedMessage)
        }
    }

    fun connect(urlStr: String, header: String?): StrResponse = runBlocking {
        val headerMap = GSON.fromJsonObject<Map<String, String>>(header).getOrNull()
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = source,
            headerMapF = headerMap,
            debugLog = logger,
            userNameSpaceOverride = userNameSpace
        )
        runCatching {
            analyzeUrl.getStrResponseAwait(useWebView = false)
        }.onFailure {
            it.printOnDebug()
        }.getOrElse {
            StrResponse(analyzeUrl.url, it.localizedMessage)
        }
    }

    fun webView(html: String?, url: String?, js: String?): String? {
        return webView(html, url, js, false)
    }

    /**
     * 使用 WebView 加载页面，并按需优先命中远端渲染缓存。
     */
    fun webView(
        html: String?,
        url: String?,
        js: String?,
        cacheFirst: Boolean
    ): String? {
        return requestWebview(
            html = html,
            url = url,
            js = js,
            cacheFirst = cacheFirst
        )
    }

    /**
     * 使用 WebView 加载页面并截获匹配 [sourceRegex] 的资源 URL。
     */
    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String
    ): String? {
        return webViewGetSource(html, url, js, sourceRegex, false, 0)
    }

    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String,
        cacheFirst: Boolean
    ): String? {
        return webViewGetSource(html, url, js, sourceRegex, cacheFirst, 0)
    }

    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String,
        cacheFirst: Boolean,
        delayTime: Long
    ): String? {
        return requestWebview(
            html = html,
            url = url,
            js = js,
            sourceRegex = sourceRegex,
            cacheFirst = cacheFirst,
            delayTime = delayTime,
            resultMode = "url"
        )
    }

    /**
     * 监听页面跳转，返回首个匹配 [overrideUrlRegex] 的 URL。
     */
    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String
    ): String? {
        return webViewGetOverrideUrl(html, url, js, overrideUrlRegex, false, 0)
    }

    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String,
        cacheFirst: Boolean
    ): String? {
        return webViewGetOverrideUrl(html, url, js, overrideUrlRegex, cacheFirst, 0)
    }

    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String,
        cacheFirst: Boolean,
        delayTime: Long
    ): String? {
        return requestWebview(
            html = html,
            url = url,
            js = js,
            overrideUrlRegex = overrideUrlRegex,
            cacheFirst = cacheFirst,
            delayTime = delayTime
        )
    }

    private fun requestWebview(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String? = null,
        overrideUrlRegex: String? = null,
        cacheFirst: Boolean = false,
        delayTime: Long = 0,
        resultMode: String? = null
    ): String? {
        return runBlocking {
            ReaderAdapterHelper.getAdapter().getStrResponseByRemoteWebview(
                RemoteWebviewRequest(
                    url = url?.trim()?.takeIf { it.isNotEmpty() },
                    html = html,
                    encode = null,
                    tag = source?.key,
                    headerMap = source?.getHeaderMap(true),
                    sourceRegex = sourceRegex,
                    javaScript = js,
                    proxy = null,
                    post = false,
                    body = null,
                    userNameSpace = userNameSpace,
                    debugLog = logger,
                    cacheFirst = cacheFirst,
                    overrideUrlRegex = overrideUrlRegex,
                    delayTime = delayTime,
                    resultMode = resultMode
                )
            )?.body
        }
    }

    fun openVideoPlayer(url: String, title: String) {
        openVideoPlayer(url, title, false)
    }

    fun openVideoPlayer(url: String, title: String, isFloat: Boolean) {
        openMediaPlayer(url, title, isAudio = false, isFloat = isFloat)
    }

    fun openAudioPlayer(url: String, title: String) {
        openAudioPlayer(url, title, false)
    }

    fun openAudioPlayer(url: String, title: String, isFloat: Boolean) {
        openMediaPlayer(url, title, isAudio = true, isFloat = isFloat)
    }

    private fun openMediaPlayer(url: String, title: String, isAudio: Boolean, isFloat: Boolean) {
        val request = MediaPlaybackRequest(
            url = url,
            title = title,
            isAudio = isAudio,
            isFloat = isFloat,
            sourceKey = source?.key,
            sourceName = source?.tag.orEmpty(),
            userNameSpace = userNameSpace
        )
        val handled = ReaderAdapterHelper.getAdapter().openMediaPlayer(request)
        if (!handled) {
            log(
                "open${if (isAudio) "Audio" else "Video"}Player: " +
                    "$title ($url, isFloat=$isFloat)"
            )
        }
    }

    fun importScript(path: String): String {
        val result = if (path.startsWith("http")) {
            cacheFile(path) ?: ""
        } else {
            if (path.startsWith("/storage")) {
                FileUtils.readText(path)
            } else {
                readTxtFile(path)
            }
        }
        if (result.isBlank()) {
            throw NoStackTraceException("$path 内容获取失败或者为空")
        }
        return result
    }

    fun cacheFile(urlStr: String): String? {
        return cacheFile(urlStr, 0)
    }

    fun cacheFile(urlStr: String, saveTime: Int = 0): String? {
        val key = md5Encode16(urlStr)
        val cacheInstance = CacheManager(userNameSpace)
        val cache = cacheInstance.getFile(key)
        if (cache.isNullOrBlank()) {
            log("首次下载 $urlStr")
            val value = ajax(urlStr) ?: return null
            cacheInstance.putFile(key, value, saveTime)
            return value
        }
        return cache
    }

    fun getCookie(tag: String, key: String? = null): String {
        val cookieStore = CookieStore(userNameSpace)
        val cookie = cookieStore.getCookie(tag)
        if (key != null) {
            val cookieMap = cookieStore.cookieToMap(cookie)
            return cookieMap[key] ?: ""
        }
        return cookie
    }

    fun downloadFile(content: String, url: String): String {
        val type = AnalyzeUrl(url).type ?: return ""
        val zipPath = FileUtils.getPath(
            FileUtils.createFolderIfNotExist(FileUtils.getCachePath()),
            md5Encode16(url) + '.' + type
        )
        FileUtils.deleteFile(zipPath)
        val zipFile = FileUtils.createFileIfNotExist(zipPath)
        val it = StringUtils.hexStringToByte(content)
        if (it.isNotEmpty()) {
            zipFile.writeBytes(it)
        }
        return zipPath.substring(FileUtils.getCachePath().length)
    }

    fun get(urlStr: String, headers: Map<String, String>): Connection.Response {
        val response = Jsoup.connect(urlStr)
            .sslSocketFactory(io.legado.app.help.http.SSLHelper.unsafeSSLSocketFactory)
            .ignoreContentType(true)
            .followRedirects(false)
            .headers(headers)
            .method(Connection.Method.GET)
            .execute()
        val cookies = response.cookies()
        val cookieStore = CookieStore(userNameSpace)
        val cookie = cookieStore.mapToCookie(cookies)
        if (cookie != null) {
            val domain = NetworkUtils.getSubDomain(urlStr)
            cookieStore.replaceCookie("${domain}_cookieJar", cookie)
        }
        return response
    }


    fun head(urlStr: String, headers: Map<String, String>): Connection.Response {
        val response = Jsoup.connect(urlStr)
            .sslSocketFactory(io.legado.app.help.http.SSLHelper.unsafeSSLSocketFactory)
            .ignoreContentType(true)
            .followRedirects(false)
            .headers(headers)
            .method(Connection.Method.HEAD)
            .execute()
        val cookies = response.cookies()
        val cookieStore = CookieStore(userNameSpace)
        val cookie = cookieStore.mapToCookie(cookies)
        if (cookie != null) {
            val domain = NetworkUtils.getSubDomain(urlStr)
            cookieStore.replaceCookie("${domain}_cookieJar", cookie)
        }
        return response
    }


    fun post(urlStr: String, body: String, headers: Map<String, String>): Connection.Response {
        val response = Jsoup.connect(urlStr)
            .sslSocketFactory(io.legado.app.help.http.SSLHelper.unsafeSSLSocketFactory)
            .ignoreContentType(true)
            .followRedirects(false)
            .requestBody(body)
            .headers(headers)
            .method(Connection.Method.POST)
            .execute()
        val cookies = response.cookies()
        val cookieStore = CookieStore(userNameSpace)
        val cookie = cookieStore.mapToCookie(cookies)
        if (cookie != null) {
            val domain = NetworkUtils.getSubDomain(urlStr)
            cookieStore.replaceCookie("${domain}_cookieJar", cookie)
        }
        return response
    }



    fun base64Decode(str: String): String {
        return EncoderUtils.base64Decode(str, 2)
    }

    fun base64Decode(str: String, flags: Int): String {
        return EncoderUtils.base64Decode(str, flags)
    }

    fun base64DecodeToByteArray(str: String?): ByteArray? {
        if (str.isNullOrBlank()) return null
        return io.legado.app.utils.Base64.decode(str, 2)
    }

    fun base64DecodeToByteArray(str: String?, flags: Int): ByteArray? {
        if (str.isNullOrBlank()) return null
        return io.legado.app.utils.Base64.decode(str, flags)
    }

    fun base64Encode(str: String): String {
        return EncoderUtils.base64Encode(str, 2)
    }

    fun base64Encode(str: String, flags: Int): String {
        return EncoderUtils.base64Encode(str, flags)
    }

    fun md5Encode(str: String): String {
        return MD5Utils.md5Encode(str)
    }

    fun md5Encode16(str: String): String {
        return MD5Utils.md5Encode16(str)
    }

    fun timeFormatUTC(time: Long, format: String, sh: Int): String {
        val utc = SimpleTimeZone(sh, "UTC")
        val simpleDateFormat = SimpleDateFormat(format, Locale.getDefault())
        simpleDateFormat.timeZone = utc
        return simpleDateFormat.format(Date(time))
    }

    fun timeFormat(time: Long): String {
        return dateFormat.format(Date(time))
    }

    fun utf8ToGbk(str: String): String {
        val utf8 = String(str.toByteArray(Charsets.UTF_8), Charsets.UTF_8)
        val unicode = String(utf8.toByteArray(Charset.forName("UTF-8")), Charset.forName("UTF-8"))
        val gbk = unicode.toByteArray(Charset.forName("GBK"))
        return String(gbk, Charsets.UTF_8)
    }

    fun encodeURI(str: String): String {
        return try {
            URLEncoder.encode(str, "UTF-8")
        } catch (e: Exception) {
            ""
        }
    }

    fun encodeURI(str: String, enc: String): String {
        return try {
            URLEncoder.encode(str, enc)
        } catch (e: Exception) {
            ""
        }
    }

    fun htmlFormat(str: String): String {
        return HtmlFormatter.formatKeepImg(str)
    }

    fun getFile(path: String): File {
        val cacheRoot = File(
            ReaderAdapterHelper.getAdapter().getCacheDir()
        ).canonicalFile
        val normalizedPath = path.trimStart('/', '\\')
        val candidate = if (normalizedPath.isEmpty()) {
            cacheRoot
        } else {
            File(normalizedPath).let { requested ->
                if (requested.isAbsolute) requested else File(cacheRoot, normalizedPath)
            }
        }.canonicalFile
        val rootPath = cacheRoot.toPath()
        val candidatePath = candidate.toPath()
        if (candidatePath != rootPath && !candidatePath.startsWith(rootPath)) {
            throw IllegalArgumentException("脚本文件路径超出缓存目录：$path")
        }
        return candidate
    }

    fun readFile(path: String): ByteArray? {
        val file = getFile(path)
        if (file.exists()) {
            return file.readBytes()
        }
        return null
    }

    fun readTxtFile(path: String): String {
        val file = getFile(path)
        if (file.exists()) {
            val charsetName = EncodingDetect.getEncode(file)
            val byArray = file.readBytes()
            return String(byArray, Charset.forName(charsetName))
        }
        return ""
    }

    fun readTxtFile(path: String, charsetName: String): String {
        val file = getFile(path)
        if (file.exists()) {
            val byArray = file.readBytes()
            return String(byArray, Charset.forName(charsetName))
        }
        return ""
    }

    fun deleteFile(path: String) {
        val file = getFile(path)
        val cacheRoot = File(
            ReaderAdapterHelper.getAdapter().getCacheDir()
        ).canonicalFile
        require(file != cacheRoot) { "不允许删除缓存根目录" }
        FileUtils.deleteFile(file.absolutePath)
    }

    fun unzipFile(zipPath: String): String {
        if (zipPath.isEmpty()) {
            return ""
        }
        val unzipPath = FileUtils.getPath(
            FileUtils.createFolderIfNotExist(FileUtils.getCachePath()),
            FileUtils.getNameExcludeExtension(zipPath)
        )
        FileUtils.deleteFile(unzipPath)
        val zipFile = getFile(zipPath)
        val unzipFolder = FileUtils.createFolderIfNotExist(unzipPath)
        ZipUtils.unzipFile(zipFile, unzipFolder)
        FileUtils.deleteFile(zipFile.absolutePath)
        return unzipPath.substring(FileUtils.getCachePath().length)
    }

    fun getTxtInFolder(unzipPath: String): String {
        if (unzipPath.isEmpty()) {
            return ""
        }
        val unzipFolder = getFile(unzipPath)
        return try {
            val files = if (unzipFolder.exists()) {
                unzipFolder.walkTopDown()
                    .filter { it.isFile }
                    .sortedBy { it.relativeTo(unzipFolder).invariantSeparatorsPath }
                    .toList()
            } else {
                emptyList()
            }
            val contents = StringBuilder()
            files.forEachIndexed { index, file ->
                val charsetName = EncodingDetect.getEncode(file)
                if (index > 0) {
                    contents.append("\n")
                }
                contents.append(String(file.readBytes(), Charset.forName(charsetName)))
            }
            contents.toString()
        } finally {
            if (unzipFolder.exists()) {
                FileUtils.deleteFile(unzipFolder.absolutePath)
            }
        }
    }

    fun getZipStringContent(url: String, path: String): String {
        val byteArray = getZipByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    fun getZipStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = getZipByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    fun getZipByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.startsWith("http://") || url.startsWith("https://")) {
            runBlocking {
                okHttpClient.newCallExt {
                    url(url)
                }.bytes()
            }
        } else {
            StringUtils.hexStringToByte(url)
        }
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == path) {
                    val bos = ByteArrayOutputStream()
                    zis.copyTo(bos)
                    return bos.toByteArray()
                }
                entry = zis.nextEntry
            }
        }
        Debug.log("getZipContent 未发现内容")
        return null
    }

    fun queryBase64TTF(base64: String?): QueryTTF? {
        val bytes = base64DecodeToByteArray(base64) ?: return null
        return QueryTTF(bytes)
    }

    fun queryTTF(str: String?): QueryTTF? {
        if (str == null) {
            return null
        }
        val key = md5Encode16(str)
        var cacheInstance = CacheManager(userNameSpace)
        cacheInstance.getQueryTTF(key)?.let { return it }
        val font = if (str.isAbsUrl()) {
            runBlocking {
                var x = cacheInstance.getByteArray(key)
                if (x == null) {
                    x = okHttpClient.newCallExt {
                        url(str)
                    }.bytes()
                    cacheInstance.put(key, x)
                }
                x
            }
        } else {
            if (str.indexOf("storage/") > 0) {
                File(str).readBytes()
            } else {
                base64DecodeToByteArray(str)
            }
        }
        if (font == null) {
            return null
        }
        val qTTF = QueryTTF(font)
        cacheInstance.put(key, qTTF)
        return qTTF
    }

    /** 把 text 里用 errorQueryTTF 编码的字符，换成 correctQueryTTF 里同轮廓的字 */
    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?,
        filter: Boolean
    ): String {
        if (errorQueryTTF == null || correctQueryTTF == null) return text
        // 用 toStringArray 而不是 toCharArray：生僻字与 emoji 占多个 char，
        // 按 char 切会把一个字符拆成两半，替换后变成乱码。
        val contentArray = text.toStringArray()
        val intArray = IntArray(1)
        contentArray.forEachIndexed { index, s ->
            val oldCode = s.codePointAt(0)
            // 空白字符原样保留，不参与映射
            if (errorQueryTTF.isBlankUnicode(oldCode)) {
                return@forEachIndexed
            }
            var glyf = errorQueryTTF.getGlyfByUnicode(oldCode)
            // 轮廓数据指向保留索引时按缺失处理
            if (errorQueryTTF.getGlyfIdByUnicode(oldCode) == 0) glyf = null
            if (filter && glyf == null) {
                contentArray[index] = ""
                return@forEachIndexed
            }
            val code = correctQueryTTF.getUnicodeByGlyf(glyf)
            if (code != 0) {
                intArray[0] = code
                contentArray[index] = String(intArray, 0, 1)
            }
        }
        return contentArray.joinToString("")
    }

    /** 三参数版本，保持与书源调用兼容（内部 filter=false） */
    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?
    ): String {
        return replaceFont(text, errorQueryTTF, correctQueryTTF, false)
    }


    fun toast(msg: Any?) {
        logger?.log("toast: $msg")
        Debug.log("toast: $msg")
    }

    fun longToast(msg: Any?) {
        logger?.log("longToast: $msg")
        Debug.log("longToast: $msg")
    }

    fun log(msg: String): String {
        logger?.log(msg)
        Debug.log(msg)
        return msg
    }

    fun logType(any: Any?) {
        if (any == null) {
            log("null")
        } else {
            log(any.javaClass.name)
        }
    }

    fun randomUUID(): String {
        return UUID.randomUUID().toString()
    }

    fun aesDecodeToByteArray(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? {
        return EncoderUtils.decryptAES(
            str.encodeToByteArray(),
            key.encodeToByteArray(),
            transformation,
            iv.encodeToByteArray()
        )
    }

    fun aesDecodeToString(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return aesDecodeToByteArray(str, key, transformation, iv)?.toString(Charsets.UTF_8)
    }

    fun aesBase64DecodeToByteArray(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? {
        return try {
            EncoderUtils.decryptBase64AES(
                str.encodeToByteArray(),
                key.encodeToByteArray(),
                transformation,
                iv.encodeToByteArray()
            )
        } catch (e: Exception) {
            log(e.localizedMessage ?: "aesDecodeToByteArrayERROR")
            null
        }
    }

    fun aesBase64DecodeToString(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return aesBase64DecodeToByteArray(str, key, transformation, iv)?.toString(Charsets.UTF_8)
    }

    fun aesEncodeToByteArray(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? {
        return try {
            EncoderUtils.encryptAES(
                data.encodeToByteArray(),
                key.encodeToByteArray(),
                transformation,
                iv.encodeToByteArray()
            )
        } catch (e: Exception) {
            e.printOnDebug()
            log(e.localizedMessage ?: "aesEncodeToByteArrayERROR")
            null
        }
    }

    fun aesEncodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return aesEncodeToByteArray(data, key, transformation, iv)?.toString(Charsets.UTF_8)
    }

    fun aesEncodeToBase64ByteArray(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? {
        return try {
            EncoderUtils.encryptAES2Base64(
                data.encodeToByteArray(),
                key.encodeToByteArray(),
                transformation,
                iv.encodeToByteArray()
            )
        } catch (e: Exception) {
            e.printOnDebug()
            log(e.localizedMessage ?: "aesEncodeToBase64ByteArrayERROR")
            null
        }
    }

    fun aesEncodeToBase64String(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return aesEncodeToBase64ByteArray(data, key, transformation, iv)?.toString(Charsets.UTF_8)
    }

    fun androidId(): String {
        return InstallationId.getOrCreate()
    }

    fun aesDecodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String {
        return AES(
            mode, padding,
            io.legado.app.utils.Base64.decode(key, 2),
            io.legado.app.utils.Base64.decode(iv, 2)
        ).decryptStr(data)
    }

    fun tripleDESDecodeStr(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String {
        return DESede(
            mode, padding,
            key.toByteArray(Charsets.UTF_8),
            iv.toByteArray(Charsets.UTF_8)
        ).decryptStr(data)
    }

    fun tripleDESDecodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String {
        return DESede(
            mode, padding,
            io.legado.app.utils.Base64.decode(key, 2),
            io.legado.app.utils.Base64.decode(iv, 2)
        ).decryptStr(data)
    }

    fun aesEncodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String {
        return AES(
            mode, padding,
            io.legado.app.utils.Base64.decode(key, 2),
            io.legado.app.utils.Base64.decode(iv, 2)
        ).encryptBase64(data)
    }

    fun desDecodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return EncoderUtils.decryptDES(
            data.encodeToByteArray(),
            key.encodeToByteArray(),
            transformation,
            iv.encodeToByteArray()
        )?.toString(Charsets.UTF_8)
    }

    fun desBase64DecodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return EncoderUtils.decryptBase64DES(
            data.encodeToByteArray(),
            key.encodeToByteArray(),
            transformation,
            iv.encodeToByteArray()
        )?.toString(Charsets.UTF_8)
    }

    fun desEncodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return EncoderUtils.encryptDES(
            data.encodeToByteArray(),
            key.encodeToByteArray(),
            transformation,
            iv.encodeToByteArray()
        )?.toString(Charsets.UTF_8)
    }

    fun desEncodeToBase64String(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? {
        return EncoderUtils.encryptDES2Base64(
            data.encodeToByteArray(),
            key.encodeToByteArray(),
            transformation,
            iv.encodeToByteArray()
        )?.toString(Charsets.UTF_8)
    }

    fun tripleDESEncodeBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String {
        return DESede(
            mode, padding,
            key.toByteArray(Charsets.UTF_8),
            iv.toByteArray(Charsets.UTF_8)
        ).encryptBase64(data)
    }

    fun tripleDESEncodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String {
        return DESede(
            mode, padding,
            io.legado.app.utils.Base64.decode(key, 2),
            io.legado.app.utils.Base64.decode(iv, 2)
        ).encryptBase64(data)
    }

    fun digestHex(data: String, algorithm: String): String {
        return cn.hutool.crypto.digest.DigestUtil.digester(algorithm).digestHex(data)
    }

    fun digestBase64Str(data: String, algorithm: String): String {
        return io.legado.app.utils.Base64.encodeToString(cn.hutool.crypto.digest.DigestUtil.digester(algorithm).digest(data), 2)
    }

    /** legado-E 兼容：字符串转字节数组（默认 UTF-8）。 */
    fun strToBytes(str: String): ByteArray {
        return str.toByteArray(Charsets.UTF_8)
    }

    /** legado-E 兼容：字符串按指定字符集转字节数组。 */
    fun strToBytes(str: String, charset: String): ByteArray {
        return str.toByteArray(charset(charset))
    }

    /** legado-E 兼容：字节数组转字符串（默认 UTF-8）。 */
    fun bytesToStr(bytes: ByteArray): String {
        return String(bytes, Charsets.UTF_8)
    }

    /** legado-E 兼容：字节数组按指定字符集转字符串。 */
    fun bytesToStr(bytes: ByteArray, charset: String): String {
        return String(bytes, charset(charset))
    }

    /** legado-E 兼容：Hex 字符串解码为字节数组。 */
    fun hexDecodeToByteArray(hex: String): ByteArray? {
        return cn.hutool.core.util.HexUtil.decodeHex(hex)
    }

    /** legado-E 兼容：Hex 字符串解码为 UTF-8 字符串。 */
    fun hexDecodeToString(hex: String): String? {
        return cn.hutool.core.util.HexUtil.decodeHexStr(hex)
    }

    /** legado-E 兼容：UTF-8 字符串编码为 Hex 字符串。 */
    fun hexEncodeToString(utf8: String): String? {
        return cn.hutool.core.util.HexUtil.encodeHexStr(utf8)
    }
}
