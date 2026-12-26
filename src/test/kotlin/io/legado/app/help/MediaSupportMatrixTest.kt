package io.legado.app.help

import io.legado.app.constant.BookType
import io.legado.app.data.entities.HttpTTS
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.DataUriUtils
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

/**
 * 引擎矩阵 E01/E03/E05/E08：书源类型、图片魔数、data URI 与 HttpTTS 导入。
 */
class MediaSupportMatrixTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `E01 modern and legacy source analyzers preserve every book source type`() {
        val modern = (0..4).joinToString(prefix = "[", postfix = "]") { type ->
            """
            {
              "bookSourceUrl":"https://modern.example/type-$type",
              "bookSourceName":"现代类型 $type",
              "bookSourceType":$type,
              "ruleContent":{"content":"#content@text"}
            }
            """.trimIndent()
        }
        assertEquals(
            listOf(0, 1, 2, 3, 4),
            SourceAnalyzer.jsonToBookSources(modern).getOrThrow().map { it.bookSourceType }
        )

        val legacyValues = listOf("\"0\"", "\"audio\"", "2", "\"FILE\"", "\"video\"")
        val legacy = legacyValues.mapIndexed { index, value ->
            """
            {
              "bookSourceUrl":"https://legacy.example/type-$index",
              "bookSourceName":"旧式类型 $index",
              "bookSourceType":$value
            }
            """.trimIndent()
        }.joinToString(prefix = "[", postfix = "]")
        val parsed = SourceAnalyzer.jsonToBookSources(legacy).getOrThrow()
        assertEquals(
            listOf(BookType.default, BookType.audio, BookType.image, BookType.file, BookType.video),
            parsed.map { it.bookSourceType }
        )
        assertEquals("旧式类型 4", parsed.last().bookSourceName)
    }

    @Test
    fun `E03 image magic detection covers all twelve declared families`() {
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00
        )
        val isoBmff = { brand: String ->
            byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70) +
                brand.toByteArray(Charsets.ISO_8859_1) + ByteArray(8)
        }
        val cases = listOf(
            Triple("jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()), "image/jpeg"),
            Triple("png", png, "image/png"),
            Triple("gif", "GIF89a\u0001\u0000".toByteArray(Charsets.ISO_8859_1), "image/gif"),
            Triple("webp", "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1), "image/webp"),
            Triple("bmp", "BM\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "image/bmp"),
            Triple("tif", byteArrayOf(0x49, 0x49, 0x2A, 0x00), "image/tiff"),
            Triple("ico", byteArrayOf(0x00, 0x00, 0x01, 0x00), "image/x-icon"),
            Triple("avif", isoBmff("avif"), "image/avif"),
            Triple("heic", isoBmff("heic"), "image/heic"),
            Triple(
                "jp2",
                byteArrayOf(
                    0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20,
                    0x0D, 0x0A, 0x87.toByte(), 0x0A
                ),
                "image/jp2"
            ),
            Triple("jxl", byteArrayOf(0xFF.toByte(), 0x0A), "image/jxl"),
            Triple(
                "svg",
                "\uFEFF  <?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"></svg>"
                    .toByteArray(Charsets.UTF_8),
                "image/svg+xml"
            )
        )

        assertEquals(12, cases.size)
        for ((extension, bytes, mime) in cases) {
            assertEquals(extension, BookHelp.detectImageExtension(bytes), extension)
            assertEquals(mime, BookHelp.imageMimeType(bytes), extension)
            assertTrue(BookHelp.isImageBytes(bytes), extension)
            val file = tempDir.resolve("image.$extension").toFile()
            Files.write(file.toPath(), bytes)
            assertEquals(mime, BookHelp.imageMimeType(file), extension)
        }
        assertEquals(
            "tif",
            BookHelp.detectImageExtension(
                byteArrayOf(0x4D, 0x4D, 0x00, 0x2A)
            )
        )
        assertNull(BookHelp.detectImageExtension(byteArrayOf(1, 2, 3, 4)))
        assertFalse(BookHelp.isImageFile(tempDir.resolve("missing").toFile()))
    }

    @Test
    fun `E05 image and binary data uris decode through the shared byte path`() {
        val png = Base64.getDecoder().decode(ONE_PIXEL_PNG)
        val base64Uri = "data:image/png;base64,$ONE_PIXEL_PNG"
        assertEquals("image/png", DataUriUtils.imageMediaType(base64Uri))
        assertArrayEquals(png, DataUriUtils.decodeImage(base64Uri))
        assertArrayEquals(png, AnalyzeUrl(base64Uri).getByteArray())

        val percentUri = "data:image/png,%89PNG%0D%0A%1A%0A"
        val percentPng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )
        assertEquals("image/png", DataUriUtils.imageMediaType(percentUri))
        assertArrayEquals(percentPng, DataUriUtils.decodeImage(percentUri))
        assertArrayEquals(percentPng, AnalyzeUrl(percentUri).getByteArray())

        assertNull(DataUriUtils.imageMediaType("data:text/plain,hello"))
        assertNull(DataUriUtils.decodeImage("data:text/plain,hello"))
        assertEquals(
            "中文",
            DataUriUtils.decode("data:text/plain;charset=utf-8,%E4%B8%AD%E6%96%87")
                ?.toString(Charsets.UTF_8)
        )
        assertNull(DataUriUtils.decode("https://example.test/not-data"))
    }

    @Test
    fun `E08 HttpTTS JSON import preserves engine fields and validates required identity`() {
        val payload = """
            {
              "id":9001,
              "name":"完整 TTS",
              "url":"https://tts.example/speak?text={{speakText}}&speed={{speakSpeed}}",
              "contentType":"audio/.*",
              "concurrentRate":"3/800",
              "loginUrl":"https://tts.example/login",
              "loginUi":[{"name":"voice","type":"select","chars":["a","b"]}],
              "header":"{\"Cookie\":\"sid=1\"}",
              "jsLib":"function helper() { return 'ok'; }",
              "enabledCookieJar":true,
              "loginCheckJs":"java.ajax('https://tts.example/check')",
              "lastUpdateTime":1797991234567
            }
        """.trimIndent()

        val tts = HttpTTS.fromJson(payload).getOrThrow()
        assertEquals(9001L, tts.id)
        assertEquals("完整 TTS", tts.name)
        assertEquals("https://tts.example/speak?text={{speakText}}&speed={{speakSpeed}}", tts.url)
        assertEquals("audio/.*", tts.contentType)
        assertEquals("3/800", tts.concurrentRate)
        assertEquals("https://tts.example/login", tts.loginUrl)
        assertNotNull(tts.loginUi)
        assertTrue(tts.loginUi!!.startsWith("["), tts.loginUi)
        assertTrue(tts.loginUi!!.contains("\"voice\""), tts.loginUi)
        assertEquals("{\"Cookie\":\"sid=1\"}", tts.header)
        assertEquals("function helper() { return 'ok'; }", tts.jsLib)
        assertEquals(true, tts.enabledCookieJar)
        assertEquals("java.ajax('https://tts.example/check')", tts.loginCheckJs)
        assertEquals(1797991234567L, tts.lastUpdateTime)

        val array = HttpTTS.fromJsonArray(
            "[$payload,{\"name\":\"最小 TTS\",\"url\":\"https://tts.example/minimal\"}]"
        ).getOrThrow()
        assertEquals(2, array.size)
        assertEquals("最小 TTS", array[1].name)
        assertEquals(null, array[1].jsLib)
        assertEquals(false, array[1].enabledCookieJar)
        assertTrue(array[1].lastUpdateTime > 0L)
        assertTrue(HttpTTS.fromJson("{\"name\":\"缺少链接\"}").isFailure)
    }

    companion object {
        private const val ONE_PIXEL_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    }
}
