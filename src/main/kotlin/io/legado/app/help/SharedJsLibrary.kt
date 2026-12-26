package io.legado.app.help

import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isJsonObject
import kotlinx.coroutines.runBlocking
import mu.KotlinLogging

/**
 * `BaseSource.jsLib` 的共享脚本加载器。
 *
 * 纯 JavaScript 会作为每次执行的前置脚本评分进独立 Rhino 作用域；JSON 对象则按
 * Android 端约定，把值里的 HTTP(S) 地址当远程脚本下载。远程源码按用户空间与 URL
 * 缓存在 CacheManager，既避免每条规则都联网，也不把不同用户的缓存混在一起。
 */
object SharedJsLibrary {

    private val logger = KotlinLogging.logger { }
    private const val REMOTE_CACHE_SECONDS = 86_400
    private const val MAX_LIBRARY_CHARS = 2_000_000

    fun resolve(jsLib: String?, userNameSpace: String): List<String> {
        if (jsLib.isNullOrBlank()) return emptyList()
        val raw = jsLib.trim()
        if (!raw.isJsonObject()) return listOf(jsLib)

        val declared = GSON.fromJsonObject<Map<String, String>>(raw).getOrNull()
            ?: throw IllegalArgumentException("jsLib 必须是 JavaScript 或 {名称: URL} JSON")
        val cache = CacheManager(userNameSpace)
        val libraries = ArrayList<String>()
        for ((name, value) in declared) {
            val url = value.trim()
            if (!isHttpUrl(url)) continue
            val key = "shared_jslib_" + MD5Utils.md5Encode16(url)
            val cached = cache.getFile(key)
            val source = if (!cached.isNullOrBlank()) {
                cached
            } else {
                val downloaded = fetch(url)
                cache.putFile(key, downloaded, REMOTE_CACHE_SECONDS)
                downloaded
            }
            if (source.isBlank()) {
                throw IllegalStateException("jsLib「$name」下载内容为空：$url")
            }
            libraries.add(source)
        }
        return libraries
    }

    private fun fetch(url: String): String {
        logger.debug("下载 jsLib: {}", url)
        val response = runBlocking {
            okHttpClient.newCallStrResponse {
                url(url)
            }
        }
        if (!response.isSuccessful()) {
            throw IllegalStateException("jsLib 下载失败 HTTP ${response.code()}：$url")
        }
        val body = response.body()
            ?: throw IllegalStateException("jsLib 下载响应为空：$url")
        if (body.length > MAX_LIBRARY_CHARS) {
            throw IllegalStateException(
                "jsLib 过大（${body.length} 字符，上限 $MAX_LIBRARY_CHARS）：$url"
            )
        }
        return body
    }

    private fun isHttpUrl(value: String): Boolean {
        return value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
    }
}
