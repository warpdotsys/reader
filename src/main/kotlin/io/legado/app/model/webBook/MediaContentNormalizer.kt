package io.legado.app.model.webBook

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.utils.GSON
import io.legado.app.utils.HtmlFormatter
import java.net.URI
import java.net.URL

/**
 * Keeps text books on the existing HTML cleanup path, while preserving raw
 * media payloads. Video sources may return an MPD manifest (`<MPD ...>`) or a
 * DPlayer-style JSON object; stripping tags from those would destroy playback.
 */
object MediaContentNormalizer {

    fun normalize(
        book: Book,
        rawContent: String?,
        baseUrl: String,
        redirectUrl: URL?
    ): String {
        val raw = rawContent ?: return ""
        if (book.type != BookType.audio && book.type != BookType.video) {
            return HtmlFormatter.formatKeepImg(raw, redirectUrl)
        }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val base = redirectUrl?.toString()?.ifBlank { null } ?: baseUrl
        return when (book.type) {
            BookType.audio -> normalizeAudio(trimmed, base)
            BookType.video -> normalizeVideo(trimmed, base)
            else -> trimmed
        }
    }

    private fun normalizeAudio(raw: String, baseUrl: String): String {
        if (raw.startsWith("<") || raw.startsWith("{") || raw.startsWith("[")) return raw
        if (!looksLikeUrl(raw)) return raw
        return resolveUrl(baseUrl, raw)
    }

    private fun normalizeVideo(raw: String, baseUrl: String): String {
        if (raw.startsWith("<")) return raw
        if (raw.startsWith("{") || raw.startsWith("[")) {
            val normalized = normalizeVideoJson(raw, baseUrl)
            if (normalized != null) return normalized
        }
        if (!looksLikeUrl(raw)) return raw
        return resolveUrl(baseUrl, raw)
    }

    private fun normalizeVideoJson(raw: String, baseUrl: String): String? {
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return null
        if (!root.isJsonObject) return null
        var changed = false
        val obj = root.asJsonObject
        val video = obj.get("video")
        when {
            video != null && video.isJsonPrimitive && video.asJsonPrimitive.isString -> {
                val original = video.asString
                val resolved = resolveUrl(baseUrl, original)
                if (resolved != original) {
                    obj.addProperty("video", resolved)
                    changed = true
                }
            }
            video != null && video.isJsonObject -> {
                changed = normalizeVideoObject(video.asJsonObject, baseUrl) || changed
            }
        }
        val topUrl = obj.get("url")
        if (topUrl != null && topUrl.isJsonPrimitive && topUrl.asJsonPrimitive.isString) {
            val original = topUrl.asString
            val resolved = resolveUrl(baseUrl, original)
            if (resolved != original) {
                obj.addProperty("url", resolved)
                changed = true
            }
        }
        return if (changed) GSON.toJson(root) else raw
    }

    private fun normalizeVideoObject(video: JsonObject, baseUrl: String): Boolean {
        var changed = false
        val url = video.get("url")
        if (url != null && url.isJsonPrimitive && url.asJsonPrimitive.isString) {
            val original = url.asString
            val resolved = resolveUrl(baseUrl, original)
            if (resolved != original) {
                video.addProperty("url", resolved)
                changed = true
            }
        }
        val quality = video.get("quality")
        if (quality != null && quality.isJsonArray) {
            for (item in quality.asJsonArray) {
                if (item is JsonElement && item.isJsonObject) {
                    val q = item.asJsonObject
                    val qUrl = q.get("url")
                    if (qUrl != null && qUrl.isJsonPrimitive && qUrl.asJsonPrimitive.isString) {
                        val original = qUrl.asString
                        val resolved = resolveUrl(baseUrl, original)
                        if (resolved != original) {
                            q.addProperty("url", resolved)
                            changed = true
                        }
                    }
                }
            }
        }
        return changed
    }

    private fun resolveUrl(baseUrl: String, value: String): String {
        val raw = value.trim()
        if (raw.isEmpty()) return raw
        if (raw.startsWith("__API_ROOT__", ignoreCase = true)) return raw
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw)) return raw
        if (baseUrl.isBlank()) return raw
        return runCatching {
            URI(baseUrl).resolve(raw).toString()
        }.recoverCatching {
            URL(URL(baseUrl), raw).toString()
        }.getOrDefault(raw)
    }

    private fun looksLikeUrl(value: String): Boolean {
        if (value.isEmpty() || value.any { it.isWhitespace() }) return false
        if (value.startsWith("/") || value.startsWith("./") || value.startsWith("../")) return true
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(value)) return true
        if (value.contains('/') || value.contains('\\')) return true
        return Regex(
            "\\.(?:mp3|m4a|aac|flac|wav|ogg|oga|opus|mp4|m3u8|mpd|flv|webm|mkv|mov|avi|ts|mpg|mpeg)(?:[?#].*)?$",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(value)
    }
}
