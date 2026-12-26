package com.htmake.reader.api.controller

import io.legado.app.utils.MD5Utils

/**
 * Cross-checked by the upload and Mongo-backup helpers before a request value
 * is used as a local path segment.
 *
 * The server runs on Windows as well as Unix-like systems. Rejecting NTFS
 * alternate-data-stream syntax, Win32 device names, control characters, and
 * trailing spaces/dots keeps the same logical path on both platforms and
 * avoids aliases such as `CON` or `file.json:stream`.
 */
internal object SafePathSegment {
    private val invalidCharacters = Regex("[\\u0000-\\u001f<>:\"/\\\\|?*]")
    private val windowsDeviceName =
        Regex("^(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?$", RegexOption.IGNORE_CASE)

    fun isValid(value: String): Boolean {
        if (value.isEmpty() || value == "." || value == "..") return false
        if (value.endsWith(' ') || value.endsWith('.')) return false
        if (invalidCharacters.containsMatchIn(value)) return false
        val deviceBase = value.substringBefore('.').trimEnd(' ', '.')
        return !windowsDeviceName.matches(deviceBase)
    }

    /**
     * 保持历史有效目录名完全不变；只有非法、过长或平台保留名才转成
     * “清洗后的可读前缀 + 原文哈希”。这样既不会让冒号/斜杠书名在
     * Windows 上写入失败，也不会与合法名称（例如把冒号改成下划线后的
     * 另一个书名）共用目录。
     */
    fun forStorage(raw: String, fallback: String = "item", maxLength: Int = 120): String {
        require(maxLength >= 40) { "maxLength must be at least 40" }
        if (raw.length <= maxLength && isValid(raw)) return raw

        val safeFallback = sanitizeCharacters(fallback)
            .trimEnd { it == ' ' || it == '.' }
            .ifEmpty { "item" }
        val sanitized = sanitizeCharacters(raw)
            .trimEnd { it == ' ' || it == '.' }
            .ifEmpty { safeFallback }
        val hash = MD5Utils.md5Encode(raw)
        val prefixBudget = maxLength - hash.length - 1
        var prefix = takePrefix(sanitized, prefixBudget)
        if (!isValid(prefix)) {
            prefix = "_" + takePrefix(prefix, prefixBudget - 1)
        }
        val candidate = "${prefix}_$hash"
        if (candidate.length <= maxLength && isValid(candidate)) return candidate

        val fallbackPrefix = takePrefix(safeFallback, prefixBudget)
            .let { if (isValid(it)) it else "_" + takePrefix(it, prefixBudget - 1) }
        return "${fallbackPrefix}_$hash"
    }

    fun forBook(name: String, author: String): String =
        forStorage("${name}_$author", fallback = "book")

    private fun sanitizeCharacters(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            val invalid = ch.code <= 0x1f || ch in "<>:\"/\\|?*"
            append(if (invalid) '_' else ch)
        }
    }

    private fun takePrefix(value: String, maxChars: Int): String {
        if (value.length <= maxChars) return value
        if (maxChars <= 0) return ""
        var end = maxChars
        if (Character.isHighSurrogate(value[end - 1])) end--
        return value.substring(0, end)
    }
}
