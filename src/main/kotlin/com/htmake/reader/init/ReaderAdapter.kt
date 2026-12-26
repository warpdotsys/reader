package com.htmake.reader.init

import com.htmake.reader.utils.RemoteWebview
import com.htmake.reader.utils.getWorkDir as extGetWorkDir
import com.htmake.reader.api.MediaPlaybackEventStore
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.adapters.MediaPlaybackRequest
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import java.io.File

object ReaderAdapter : ReaderAdapterInterface {

    override fun getWorkDir(subPath: String): String {
        return extGetWorkDir(subPath)
    }

    override fun getWorkDir(vararg subDirFiles: String): String {
        return extGetWorkDir(getRelativePath(*subDirFiles))
    }

    fun getRelativePath(vararg subDirFiles: String): String {
        val path = StringBuilder("")
        subDirFiles.forEach {
            if (it.isNotEmpty()) {
                path.append(File.separator).append(it)
            }
        }
        return path.toString().let {
            if (it.startsWith("/")) {
                it.substring(1)
            } else {
                val relativePath = it
                relativePath
            }
        }
    }

    override fun getCacheDir(): String {
        return getWorkDir("storage", "cache")
    }

    override fun openMediaPlayer(request: MediaPlaybackRequest): Boolean {
        return MediaPlaybackEventStore.default.enqueue(request) != null
    }

    override suspend fun getStrResponseByRemoteWebview(
        url: String?,
        html: String?,
        encode: String?,
        tag: String?,
        headerMap: Map<String, String>?,
        sourceRegex: String?,
        javaScript: String?,
        proxy: String?,
        post: Boolean,
        body: String?,
        userNameSpace: String,
        debugLog: DebugLog?
    ): StrResponse? {
        return getStrResponseByRemoteWebview(
            RemoteWebviewRequest(
                url = url,
                html = html,
                encode = encode,
                tag = tag,
                headerMap = headerMap,
                sourceRegex = sourceRegex,
                javaScript = javaScript,
                proxy = proxy,
                post = post,
                body = body,
                userNameSpace = userNameSpace,
                debugLog = debugLog
            )
        )
    }

    override suspend fun getStrResponseByRemoteWebview(
        request: RemoteWebviewRequest
    ): StrResponse? {
        val encodeStr = request.encode?.takeIf { it.isNotEmpty() }
            ?: request.headerMap?.get("charset")
        return RemoteWebview.getStrResponse(
            url = request.url,
            html = request.html,
            encode = encodeStr,
            tag = request.tag,
            headerMap = request.headerMap,
            sourceRegex = request.sourceRegex,
            javaScript = request.javaScript,
            proxy = request.proxy,
            post = request.post,
            body = request.body,
            userNameSpace = request.userNameSpace,
            debugLog = request.debugLog,
            cacheFirst = request.cacheFirst,
            overrideUrlRegex = request.overrideUrlRegex,
            delayTime = request.delayTime,
            resultMode = request.resultMode,
            ruleResult = request.ruleResult,
            isRule = request.isRule
        )
    }
}
