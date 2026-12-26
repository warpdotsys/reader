package com.htmake.reader.utils

import com.htmake.reader.license.LicenseService
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.getProxyClient
import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.http.postJson
import io.legado.app.model.DebugLog
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

object RemoteWebview {

    var remoteWebviewApi: String = ""

    /**
     * 渲染器默认单次作业超时为 30 秒；引擎侧留出余量并在协程层再设一道
     * 硬超时，避免远端卡死时长期占住调用线程。
     */
    @Volatile
    internal var requestTimeoutMs: Long = 40_000L

    fun setRemoteApi(remoteApi: String) {
        remoteWebviewApi = remoteApi
    }

    suspend fun getStrResponse(
        url: String? = null,
        html: String? = null,
        encode: String? = null,
        tag: String? = null,
        headerMap: Map<String, String>? = null,
        sourceRegex: String? = null,
        javaScript: String? = null,
        proxy: String? = null,
        post: Boolean = false,
        body: String? = null,
        userNameSpace: String = "",
        debugLog: DebugLog? = null,
        cacheFirst: Boolean = false,
        overrideUrlRegex: String? = null,
        delayTime: Long = 0,
        resultMode: String? = null,
        ruleResult: String? = null,
        isRule: Boolean = false
    ): StrResponse {
        if (!LicenseService.policy().feature("remoteWebview")) {
            throw Exception("当前许可证未开启远程 WebView")
        }
        if (remoteWebviewApi.isEmpty()) {
            throw Exception("不支持webview")
        }
        var remoteApi = remoteWebviewApi + "/render.html"
        // sourceHost 用来给会话状态分目录：同一用户访问同一站点复用 cookie，
        // 不同用户、不同站点互相隔离。取 url 的域名，取不到就传空。
        val sourceHost = url?.let {
            runCatching { URI(it).host ?: "" }.getOrDefault("")
        } ?: ""

        var requestBody = jsonEncode(
            mapOf(
                "url" to url,
                "html" to html,
                "headers" to headerMap,
                "js_source" to javaScript,
                "proxy" to proxy,
                "http_method" to if (post) "POST" else "GET",
                "body" to body,
                "encode" to encode,
                "tag" to tag,
                "sourceRegex" to sourceRegex,
                // 会话隔离两个键，见 webview/src/state.js
                "userNS" to userNameSpace,
                "sourceHost" to sourceHost,
                "cacheFirst" to cacheFirst,
                "overrideUrlRegex" to overrideUrlRegex,
                "delayTime" to delayTime.coerceAtLeast(0),
                "resultMode" to resultMode,
                "result" to ruleResult,
                "isRule" to isRule
            )
        )
        val timeoutMs = requestTimeoutMs.coerceAtLeast(1L)
        val client = getProxyClient(debugLog = debugLog).newBuilder()
            // HTTP 客户端比协程硬超时多留 5 秒，由 withTimeout 负责及时取消。
            .readTimeout(timeoutMs + 5_000L, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs + 5_000L, TimeUnit.MILLISECONDS)
            .build()
        val strResponse = try {
            withTimeout(timeoutMs) {
                client.newCallStrResponse {
                    url(remoteApi)
                    postJson(requestBody)
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("WebView 请求超时（${timeoutMs}ms）", e)
        }
        if (url != null) {
            val domain = NetworkUtils.getSubDomain(url)
            if (domain.length > 0) {
                val cookieList = strResponse.raw.headers("Set-Cookie")
                if (cookieList.size > 0) {
                    val cookieStore = CookieStore(userNameSpace)
                    cookieList.forEach {
                        cookieStore.replaceCookie("${domain}_cookieJar", it)
                    }
                }
            }
        }
        return StrResponse(url ?: "", strResponse.body)
    }
}
