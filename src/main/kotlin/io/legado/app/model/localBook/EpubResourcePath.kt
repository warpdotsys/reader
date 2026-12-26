package io.legado.app.model.localBook

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * EPUB 包内资源 href 规范化。
 *
 * EPUB 的 XHTML 常用百分号编码、查询参数、fragment、反斜杠和相对路径引用
 * 图片。这里只解析包内路径，不触碰宿主机文件；所有 `..` 都被限制在根目录，
 * 因此恶意 href 最多找不到资源，不能逃出 EPUB 归档。
 */
internal object EpubResourcePath {

    private val schemePattern = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)

    fun isExternal(rawHref: String?): Boolean {
        val value = rawHref?.trim().orEmpty()
        return value.startsWith("//") || schemePattern.containsMatchIn(value)
    }

    fun resolve(baseHref: String?, rawHref: String?): String? {
        val raw = rawHref?.trim().orEmpty()
        if (raw.isEmpty() || isExternal(raw)) return null
        val rawPath = stripQueryAndFragment(raw).replace('\\', '/')
        val basePath = stripQueryAndFragment(baseHref.orEmpty()).replace('\\', '/')
        val combined = if (rawPath.startsWith('/')) {
            rawPath.trimStart('/')
        } else {
            val baseDir = basePath.substringBeforeLast('/', "")
            if (baseDir.isEmpty()) rawPath else "$baseDir/$rawPath"
        }
        return normalizePath(combined)
    }

    fun lookupPaths(href: String?, baseHref: String? = null): List<String> {
        val raw = href?.trim().orEmpty()
        if (raw.isEmpty() || isExternal(raw)) return emptyList()
        val paths = LinkedHashSet<String>()
        resolve(baseHref, raw)?.let(paths::add)
        normalizePath(raw)?.let(paths::add)
        normalizeRaw(raw)?.let(paths::add)
        if (!baseHref.isNullOrBlank()) {
            val baseDir = stripQueryAndFragment(baseHref).replace('\\', '/')
                .substringBeforeLast('/', "")
            val rawPath = stripQueryAndFragment(raw).replace('\\', '/')
            normalizeRaw(if (baseDir.isEmpty()) rawPath else "$baseDir/$rawPath")
                ?.let(paths::add)
        }
        return paths.toList()
    }

    fun normalizePath(value: String): String? =
        normalizeSegments(decodePercent(stripQueryAndFragment(value).replace('\\', '/')))

    private fun normalizeRaw(value: String): String? =
        normalizeSegments(stripQueryAndFragment(value).replace('\\', '/'))

    private fun normalizeSegments(path: String): String? {
        val segments = ArrayList<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(segment)
            }
        }
        return segments.joinToString("/").takeIf { it.isNotEmpty() }
    }

    private fun decodePercent(value: String): String {
        if ('%' !in value) return value
        return runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(value)
    }

    private fun stripQueryAndFragment(value: String): String {
        var end = value.length
        val query = value.indexOf('?')
        if (query >= 0) end = minOf(end, query)
        val fragment = value.indexOf('#')
        if (fragment >= 0) end = minOf(end, fragment)
        return value.substring(0, end)
    }
}
