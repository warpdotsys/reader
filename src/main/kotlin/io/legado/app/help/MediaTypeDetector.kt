package io.legado.app.help

import java.io.File
import java.util.Locale
import kotlin.math.min

enum class MediaKind {
    IMAGE,
    AUDIO,
    VIDEO,
    PLAYLIST,
    MANIFEST
}

data class MediaProbe(
    val mimeType: String,
    val kind: MediaKind,
    val fromMagic: Boolean
) {
    val isAudioOrVideo: Boolean
        get() = kind == MediaKind.AUDIO || kind == MediaKind.VIDEO

    val isStreamableMedia: Boolean
        get() = kind == MediaKind.AUDIO ||
            kind == MediaKind.VIDEO ||
            kind == MediaKind.PLAYLIST ||
            kind == MediaKind.MANIFEST
}

object MediaTypeDetector {
    private const val PROBE_BYTES = 4096
    private const val TS_PACKET = 188

    private val extensionTypes = mapOf(
        "mp3" to (MediaKind.AUDIO to "audio/mpeg"),
        "m4a" to (MediaKind.AUDIO to "audio/mp4"),
        "m4b" to (MediaKind.AUDIO to "audio/mp4"),
        "aac" to (MediaKind.AUDIO to "audio/aac"),
        "flac" to (MediaKind.AUDIO to "audio/flac"),
        "wav" to (MediaKind.AUDIO to "audio/wav"),
        "ogg" to (MediaKind.AUDIO to "audio/ogg"),
        "oga" to (MediaKind.AUDIO to "audio/ogg"),
        "opus" to (MediaKind.AUDIO to "audio/ogg"),
        "wma" to (MediaKind.AUDIO to "audio/x-ms-wma"),
        "amr" to (MediaKind.AUDIO to "audio/amr"),
        "mid" to (MediaKind.AUDIO to "audio/midi"),
        "midi" to (MediaKind.AUDIO to "audio/midi"),
        "mp4" to (MediaKind.VIDEO to "video/mp4"),
        "m4v" to (MediaKind.VIDEO to "video/mp4"),
        "webm" to (MediaKind.VIDEO to "video/webm"),
        "mkv" to (MediaKind.VIDEO to "video/x-matroska"),
        "mov" to (MediaKind.VIDEO to "video/quicktime"),
        "avi" to (MediaKind.VIDEO to "video/x-msvideo"),
        "flv" to (MediaKind.VIDEO to "video/x-flv"),
        "ts" to (MediaKind.VIDEO to "video/mp2t"),
        "mpg" to (MediaKind.VIDEO to "video/mpeg"),
        "mpeg" to (MediaKind.VIDEO to "video/mpeg"),
        "3gp" to (MediaKind.VIDEO to "video/3gpp"),
        "wmv" to (MediaKind.VIDEO to "video/x-ms-wmv"),
        "m3u8" to (MediaKind.PLAYLIST to "application/vnd.apple.mpegurl"),
        "mpd" to (MediaKind.MANIFEST to "application/dash+xml")
    )

    fun detect(bytes: ByteArray, fileName: String? = null): MediaProbe? {
        if (bytes.isEmpty()) return null
        BookHelp.imageMimeType(bytes)?.let {
            return MediaProbe(it, MediaKind.IMAGE, true)
        }
        detectTextManifest(bytes)?.let { return it }
        detectMagic(bytes)?.let { return it }
        val extension = fileName
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val mapped = extensionTypes[extension] ?: return null
        return MediaProbe(mapped.second, mapped.first, false)
    }

    fun detect(file: File): MediaProbe? {
        if (!file.isFile || file.length() <= 0L) return null
        val length = min(file.length(), PROBE_BYTES.toLong()).toInt()
        val buffer = ByteArray(length)
        val count = runCatching {
            file.inputStream().use { it.readNBytes(buffer, 0, length) }
        }.getOrDefault(-1)
        if (count <= 0) return null
        return detect(if (count == buffer.size) buffer else buffer.copyOf(count), file.name)
    }

    private fun detectTextManifest(bytes: ByteArray): MediaProbe? {
        val length = min(bytes.size, 1024)
        val text = String(bytes, 0, length, Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (text.startsWith("#EXTM3U", ignoreCase = true)) {
            return MediaProbe("application/vnd.apple.mpegurl", MediaKind.PLAYLIST, true)
        }
        if (text.startsWith("<") && text.contains("<MPD", ignoreCase = true)) {
            return MediaProbe("application/dash+xml", MediaKind.MANIFEST, true)
        }
        return null
    }

    private fun detectMagic(bytes: ByteArray): MediaProbe? {
        if (matchesAscii(bytes, 0, "fLaC")) {
            return MediaProbe("audio/flac", MediaKind.AUDIO, true)
        }
        if (matchesAscii(bytes, 0, "OggS")) {
            return MediaProbe("audio/ogg", MediaKind.AUDIO, true)
        }
        if (matchesAscii(bytes, 0, "#!AMR")) {
            return MediaProbe("audio/amr", MediaKind.AUDIO, true)
        }
        if (matchesAscii(bytes, 0, "MThd")) {
            return MediaProbe("audio/midi", MediaKind.AUDIO, true)
        }
        if (matchesAscii(bytes, 0, "ID3")) {
            return MediaProbe("audio/mpeg", MediaKind.AUDIO, true)
        }
        if (matchesAscii(bytes, 0, "FLV")) {
            return MediaProbe("video/x-flv", MediaKind.VIDEO, true)
        }
        if (bytes.size >= 12 && matchesAscii(bytes, 0, "RIFF")) {
            if (matchesAscii(bytes, 8, "WAVE")) {
                return MediaProbe("audio/wav", MediaKind.AUDIO, true)
            }
            if (matchesAscii(bytes, 8, "AVI ")) {
                return MediaProbe("video/x-msvideo", MediaKind.VIDEO, true)
            }
        }
        if (bytes.size >= 12 && matchesAscii(bytes, 4, "ftyp")) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            return when (brand) {
                "M4A ", "M4B ", "F4A ", "F4B " ->
                    MediaProbe("audio/mp4", MediaKind.AUDIO, true)
                "qt  " -> MediaProbe("video/quicktime", MediaKind.VIDEO, true)
                else -> if (brand.startsWith("3gp")) {
                    MediaProbe("video/3gpp", MediaKind.VIDEO, true)
                } else {
                    MediaProbe("video/mp4", MediaKind.VIDEO, true)
                }
            }
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x1A.toByte() &&
            bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() &&
            bytes[3] == 0xA3.toByte()
        ) {
            return MediaProbe("video/webm", MediaKind.VIDEO, true)
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x30.toByte() &&
            bytes[1] == 0x26.toByte() &&
            bytes[2] == 0xB2.toByte() &&
            bytes[3] == 0x75.toByte()
        ) {
            return MediaProbe("video/x-ms-wmv", MediaKind.VIDEO, true)
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x00.toByte() &&
            bytes[1] == 0x00.toByte() &&
            bytes[2] == 0x01.toByte() &&
            bytes[3] == 0xBA.toByte()
        ) {
            return MediaProbe("video/mpeg", MediaKind.VIDEO, true)
        }
        if (bytes.size > TS_PACKET * 2 &&
            bytes[0] == 0x47.toByte() &&
            bytes[TS_PACKET] == 0x47.toByte() &&
            bytes[TS_PACKET * 2] == 0x47.toByte()
        ) {
            return MediaProbe("video/mp2t", MediaKind.VIDEO, true)
        }
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xF6) == 0xF0) {
                return MediaProbe("audio/aac", MediaKind.AUDIO, true)
            }
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && (b1 and 0x06) != 0) {
                return MediaProbe("audio/mpeg", MediaKind.AUDIO, true)
            }
        }
        return null
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, text: String): Boolean {
        if (offset < 0 || offset + text.length > bytes.size) return false
        for (index in text.indices) {
            if (bytes[offset + index].toInt() and 0xFF != text[index].code) return false
        }
        return true
    }
}
