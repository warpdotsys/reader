package io.legado.app.help

sealed interface MediaRangeResult {
    data object Full : MediaRangeResult
    data class Partial(val start: Long, val end: Long, val total: Long) : MediaRangeResult
    data object Unsatisfiable : MediaRangeResult
}

object MediaByteRange {
    fun parse(header: String?, total: Long): MediaRangeResult {
        if (header.isNullOrBlank()) return MediaRangeResult.Full
        if (total <= 0L) return MediaRangeResult.Unsatisfiable
        val raw = header.trim()
        if (!raw.startsWith("bytes=", ignoreCase = true)) return MediaRangeResult.Full
        val spec = raw.substringAfter('=').trim()
        if (spec.isEmpty() || spec.contains(',')) return MediaRangeResult.Unsatisfiable
        val dash = spec.indexOf('-')
        if (dash < 0) return MediaRangeResult.Unsatisfiable
        val startText = spec.substring(0, dash).trim()
        val endText = spec.substring(dash + 1).trim()
        if (startText.isEmpty()) {
            val suffixLength = endText.toLongOrNull() ?: return MediaRangeResult.Unsatisfiable
            if (suffixLength <= 0L) return MediaRangeResult.Unsatisfiable
            val start = (total - suffixLength).coerceAtLeast(0L)
            return MediaRangeResult.Partial(start, total - 1L, total)
        }
        val start = startText.toLongOrNull() ?: return MediaRangeResult.Unsatisfiable
        if (start < 0L || start >= total) return MediaRangeResult.Unsatisfiable
        val end = if (endText.isEmpty()) {
            total - 1L
        } else {
            endText.toLongOrNull() ?: return MediaRangeResult.Unsatisfiable
        }
        if (end < start) return MediaRangeResult.Unsatisfiable
        return MediaRangeResult.Partial(start, minOf(end, total - 1L), total)
    }
}
