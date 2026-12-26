package com.htmake.reader.api.controller

import java.io.File
import java.net.URLConnection
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

internal object WebdavProtocolPolicy {
    private const val MAX_LOCK_SECONDS = 7L * 24L * 3600L
    private val httpDateOut: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .withZone(ZoneOffset.UTC)
    private val httpDateParsers: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.RFC_1123_DATE_TIME,
        DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss zzz", Locale.US),
        DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy", Locale.US)
    )

    fun formatHttpDate(epochMillis: Long): String = httpDateOut.format(Instant.ofEpochMilli(epochMillis))

    fun parseHttpDate(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        for (formatter in httpDateParsers) {
            try {
                return formatter.parse(text).let { parsed ->
                    java.time.ZonedDateTime.from(parsed).toInstant().toEpochMilli()
                }
            } catch (_: DateTimeParseException) {
            } catch (_: RuntimeException) {
            }
        }
        return null
    }

    fun normalizePropfindDepth(raw: String?): String? {
        val value = raw?.trim()?.lowercase(Locale.ROOT)
        if (value.isNullOrEmpty()) return "infinity"
        return when (value) {
            "0", "1", "infinity" -> value
            else -> null
        }
    }

    fun normalizeLockDepth(raw: String?, isCollection: Boolean): String? {
        val value = raw?.trim()?.lowercase(Locale.ROOT)
        val normalized = if (value.isNullOrEmpty()) {
            if (isCollection) "infinity" else "0"
        } else {
            when (value) {
                "0", "infinity" -> value
                else -> return null
            }
        }
        return if (isCollection) normalized else "0"
    }

    fun normalizeCopyDepth(raw: String?): String? {
        val value = raw?.trim()?.lowercase(Locale.ROOT)
        if (value.isNullOrEmpty()) return "infinity"
        return when (value) {
            "0", "infinity" -> value
            else -> null
        }
    }

    fun parseTimeoutMillis(raw: String?): Long {
        val parts = raw?.split(',')?.map { it.trim() }.orEmpty()
        val requestedSeconds = parts.firstNotNullOfOrNull { part ->
            Regex("""Second-(\d+)""", RegexOption.IGNORE_CASE)
                .find(part)
                ?.groupValues
                ?.getOrNull(1)
                ?.toLongOrNull()
        } ?: if (parts.any { it.equals("Infinite", ignoreCase = true) }) {
            MAX_LOCK_SECONDS
        } else {
            3600L
        }
        return requestedSeconds.coerceIn(1L, MAX_LOCK_SECONDS) * 1000L
    }

    fun etag(file: File): String =
        "\"${file.length().toString(16)}-${file.lastModified().toString(16)}\""

    fun win32FileAttributes(file: File): String = if (file.isDirectory) "00000010" else "00000020"

    fun contentType(file: File): String {
        val extension = file.extension.lowercase(Locale.ROOT)
        val explicit = when (extension) {
            "txt", "log", "md", "csv" -> "text/plain; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "xml" -> "application/xml; charset=utf-8"
            "html", "htm" -> "text/html; charset=utf-8"
            "xhtml" -> "application/xhtml+xml"
            "opf" -> "application/oebps-package+xml"
            "epub" -> "application/epub+zip"
            "cbz" -> "application/vnd.comicbook+zip"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            else -> null
        }
        return explicit
            ?: URLConnection.guessContentTypeFromName(file.name)
            ?: "application/octet-stream"
    }
}