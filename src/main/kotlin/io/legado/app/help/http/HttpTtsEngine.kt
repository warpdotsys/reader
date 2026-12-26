package io.legado.app.help.http

import com.script.ScriptException
import io.legado.app.data.entities.HttpTTS
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.MediaKind
import io.legado.app.help.MediaTypeDetector
import io.legado.app.model.Debug
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import mu.KLogger
import mu.KotlinLogging
import okhttp3.Response
import org.mozilla.javascript.WrappedException
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.min

data class TtsAudioResult(
    val bytes: ByteArray,
    val contentType: String,
    val fallback: Boolean = false
)

/**
 * Engine-level HTTP TTS loader:
 * - evaluates loginCheckJs like the controller did before,
 * - retries timeouts, connection failures, malformed/empty responses,
 * - validates declared response types,
 * - returns a short silent WAV when the upstream remains unavailable so the
 *   reader's playback queue does not stop on a single bad TTS response.
 */
object HttpTtsEngine {
    private val logger: KLogger = KotlinLogging.logger { }

    suspend fun fetch(
        httpTts: HttpTTS,
        speakText: String,
        speechRate: Int,
        maxAttempts: Int = 5,
        retryDelayMs: Long = 100L,
        fallbackOnFailure: Boolean = true
    ): TtsAudioResult {
        val attempts = maxAttempts.coerceAtLeast(1)
        var lastError: Throwable? = null
        for (attempt in 1..attempts) {
            currentCoroutineContext().ensureActive()
            try {
                return fetchOnce(httpTts, speakText, speechRate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ScriptException) {
                throw e
            } catch (e: WrappedException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                val retryable = attempt < attempts
                logger.warn(
                    "HTTP TTS failed (attempt {}/{}, textLength={}): {}",
                    attempt,
                    attempts,
                    speakText.length,
                    e.message ?: e.javaClass.simpleName
                )
                if (retryable) {
                    delay(retryDelayMs.coerceAtLeast(0L) * attempt)
                }
            }
        }
        if (fallbackOnFailure) {
            logger.warn(
                "HTTP TTS failed after {} attempts, using silent audio fallback",
                attempts
            )
            return TtsAudioResult(
                bytes = silentWav(),
                contentType = "audio/wav",
                fallback = true
            )
        }
        throw lastError ?: NoStackTraceException("TTS 请求失败")
    }

    private suspend fun fetchOnce(
        httpTts: HttpTTS,
        speakText: String,
        speechRate: Int
    ): TtsAudioResult {
        val analyzeUrl = AnalyzeUrl(
            mUrl = httpTts.url,
            speakText = speakText,
            speakSpeed = speechRate,
            source = httpTts,
            headerMapF = httpTts.getHeaderMap(true),
            debugLog = Debug
        )
        var response = analyzeUrl.getResponseAwait()
        val checkJs = httpTts.loginCheckJs
        if (!checkJs.isNullOrBlank()) {
            response = analyzeUrl.evalJS(checkJs, response) as? Response
                ?: throw NoStackTraceException("TTS loginCheckJs 未返回 HTTP 响应")
        }
        response.use { res ->
            if (!res.isSuccessful) {
                val body = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                throw NoStackTraceException(
                    "TTS HTTP ${res.code}" + body.take(240).let { if (it.isBlank()) "" else "：$it" }
                )
            }
            val bytes = res.body?.bytes() ?: throw NoStackTraceException("TTS 响应为空")
            if (bytes.isEmpty()) throw NoStackTraceException("TTS 返回了空音频")

            val headerType = res.header("Content-Type")?.trim().orEmpty()
            val normalizedHeader = headerType.substringBefore(';').trim().lowercase(Locale.ROOT)
            if (normalizedHeader == "application/json" || normalizedHeader.endsWith("+json")) {
                throw NoStackTraceException(
                    "TTS 返回了 JSON 错误：" + bytes.toString(Charsets.UTF_8).take(240)
                )
            }
            val configuredType = httpTts.contentType?.trim().orEmpty()
            if (configuredType.isNotEmpty() && headerType.isNotEmpty()) {
                if (!Regex(configuredType).matches(headerType)) {
                    throw NoStackTraceException("TTS 返回的 Content-Type 不符合配置：$headerType")
                }
            }

            val probe = MediaTypeDetector.detect(bytes)
            if (probe?.kind != MediaKind.AUDIO && configuredType.isEmpty() && looksLikeJson(bytes)) {
                throw NoStackTraceException(
                    "TTS 返回了非音频文本：" + bytes.toString(Charsets.UTF_8).take(240)
                )
            }
            val outputType = when {
                probe?.kind == MediaKind.AUDIO -> probe.mimeType
                headerType.isNotEmpty() &&
                    normalizedHeader != "application/octet-stream" ->
                    normalizedHeader
                else -> "audio/mpeg"
            }
            return TtsAudioResult(bytes = bytes, contentType = outputType)
        }
    }

    private fun looksLikeJson(bytes: ByteArray): Boolean {
        val length = min(bytes.size, 256)
        val text = String(bytes, 0, length, Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return text.startsWith("{") || text.startsWith("[")
    }

    internal fun silentWav(durationMs: Int = 120, sampleRate: Int = 8000): ByteArray {
        val samples = (sampleRate.toLong() * durationMs.coerceAtLeast(1) / 1000L)
            .coerceAtLeast(1L)
            .coerceAtMost(Int.MAX_VALUE.toLong() / 2L)
            .toInt()
        val dataSize = samples * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        fun ascii(value: String) = out.write(value.toByteArray(Charsets.US_ASCII))
        fun le16(value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
        }
        fun le32(value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }
        ascii("RIFF")
        le32(36 + dataSize)
        ascii("WAVE")
        ascii("fmt ")
        le32(16)
        le16(1)
        le16(1)
        le32(sampleRate)
        le32(sampleRate * 2)
        le16(2)
        le16(16)
        ascii("data")
        le32(dataSize)
        out.write(ByteArray(dataSize))
        return out.toByteArray()
    }
}
