package io.legado.app.utils

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Locale

/**
 * data: URI 解码。支持 base64 与百分号编码的 data:image/...，
 * 供正文插图、封面缓存和 AnalyzeUrl 共用，避免两套解析行为不一致。
 */
object DataUriUtils {
    private data class Parsed(val metadata: String, val payload: String)

    fun isDataUri(src: String?): Boolean {
        val text = src?.trimStart() ?: return false
        return text.startsWith("data:", true)
    }

    fun imageMediaType(src: String?): String? {
        val parsed = parse(src) ?: return null
        val mediaType = parsed.metadata.substringBefore(';').trim().lowercase(Locale.ROOT)
        return mediaType.takeIf { it.startsWith("image/") && it.length > 6 }
    }

    fun decode(src: String?): ByteArray? {
        val parsed = parse(src) ?: return null
        val flags = parsed.metadata.split(';')
            .drop(1)
            .map { it.trim().lowercase(Locale.ROOT) }
        val bytes = percentDecode(parsed.payload)
        return try {
            if ("base64" in flags) Base64.getMimeDecoder().decode(bytes) else bytes
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun decodeImage(src: String?): ByteArray? {
        if (imageMediaType(src) == null) return null
        return decode(src)
    }

    private fun parse(src: String?): Parsed? {
        val text = src?.trim() ?: return null
        if (!text.startsWith("data:", true)) return null
        val comma = text.indexOf(',')
        if (comma < 5) return null
        return Parsed(text.substring(5, comma), text.substring(comma + 1))
    }

    private fun percentDecode(text: String): ByteArray {
        val input = text.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(input.size)
        var i = 0
        while (i < input.size) {
            val b = input[i].toInt() and 0xFF
            if (b == 0x25 && i + 2 < input.size) {
                val hi = hexValue(input[i + 1])
                val lo = hexValue(input[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            out.write(b)
            i++
        }
        return out.toByteArray()
    }

    private fun hexValue(b: Byte): Int {
        val v = b.toInt() and 0xFF
        return when (v) {
            in 0x30..0x39 -> v - 0x30
            in 0x41..0x46 -> v - 0x41 + 10
            in 0x61..0x66 -> v - 0x61 + 10
            else -> -1
        }
    }
}
