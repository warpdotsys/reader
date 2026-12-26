package io.legado.app.adapters

import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog

data class RemoteWebviewRequest(
    val url: String? = null,
    val html: String? = null,
    val encode: String? = null,
    val tag: String? = null,
    val headerMap: Map<String, String>? = null,
    val sourceRegex: String? = null,
    val javaScript: String? = null,
    val proxy: String? = null,
    val post: Boolean = false,
    val body: String? = null,
    val userNameSpace: String = "",
    val debugLog: DebugLog? = null,
    val cacheFirst: Boolean = false,
    val overrideUrlRegex: String? = null,
    val delayTime: Long = 0,
    val resultMode: String? = null,
    val ruleResult: String? = null,
    val isRule: Boolean = false
)

data class MediaPlaybackRequest(
    val url: String,
    val title: String = "",
    val isAudio: Boolean = false,
    val isFloat: Boolean = false,
    val sourceKey: String? = null,
    val sourceName: String = "",
    val userNameSpace: String = ""
)

interface ReaderAdapterInterface {

    fun getWorkDir(vararg subDirFiles: String): String

    fun getWorkDir(subPath: String = ""): String

    fun getCacheDir(): String

    suspend fun getStrResponseByRemoteWebview(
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
        debugLog: DebugLog? = null
    ): StrResponse?

    /**
     * 扩展版 WebView 请求入口。旧适配器无需立即改造：默认实现把请求降级到
     * 原有参数集，新增字段保持默认值。宿主实现该重载即可支持缓存、延迟、
     * 跳转 URL 截获以及 sourceRegex 返回 URL/响应体两种语义。
     */
    suspend fun getStrResponseByRemoteWebview(
        request: RemoteWebviewRequest
    ): StrResponse? = getStrResponseByRemoteWebview(
        url = request.url,
        html = request.html,
        encode = request.encode,
        tag = request.tag,
        headerMap = request.headerMap,
        sourceRegex = request.sourceRegex,
        javaScript = request.javaScript,
        proxy = request.proxy,
        post = request.post,
        body = request.body,
        userNameSpace = request.userNameSpace,
        debugLog = request.debugLog
    )

    /**
     * 书源 JS 调用 openVideoPlayer/openAudioPlayer 时的宿主出口。
     * 返回 true 表示宿主已接管播放；返回 false 时引擎会写入调试日志。
     */
    fun openMediaPlayer(request: MediaPlaybackRequest): Boolean = false
}
