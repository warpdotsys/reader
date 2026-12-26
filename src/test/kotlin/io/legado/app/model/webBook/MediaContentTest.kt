package io.legado.app.model.webBook

import com.google.gson.JsonParser
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URL

class MediaContentTest {

    private val chapterUrl = URL("https://example.com/chapters/one/index.html")

    @Test
    fun `text content keeps the existing html cleanup and image absolutization`() {
        val output = MediaContentNormalizer.normalize(
            Book(bookUrl = "book", name = "text", type = BookType.default),
            "<div><p>正文</p><img src=\"../img/a.png\"/></div>",
            "https://example.com/chapters/one/index.html",
            chapterUrl
        )
        assertTrue(output.contains("正文"))
        assertTrue(output.contains("https://example.com/chapters/img/a.png"), output)
        assertTrue(!output.contains("<div>"))
    }

    @Test
    fun `audio and plain video urls resolve against the redirect url`() {
        val audio = MediaContentNormalizer.normalize(
            Book(bookUrl = "book", name = "audio", type = BookType.audio),
            "../audio/chapter.mp3",
            "https://example.com/chapters/one/index.html",
            chapterUrl
        )
        val video = MediaContentNormalizer.normalize(
            Book(bookUrl = "book", name = "video", type = BookType.video),
            "/media/chapter.m3u8?token=a",
            "https://example.com/chapters/one/index.html",
            chapterUrl
        )

        assertEquals("https://example.com/chapters/audio/chapter.mp3", audio)
        assertEquals("https://example.com/media/chapter.m3u8?token=a", video)
    }

    @Test
    fun `video mpd xml is preserved instead of being stripped by html formatter`() {
        val manifest = """<?xml version="1.0"?><MPD mediaPresentationDuration="PT5S"><Period/></MPD>"""
        val output = MediaContentNormalizer.normalize(
            Book(bookUrl = "book", name = "video", type = BookType.video),
            "  $manifest  ",
            "https://example.com/chapters/one/index.html",
            chapterUrl
        )

        assertEquals(manifest, output)
    }

    @Test
    fun `video json resolves media and quality urls while preserving fields`() {
        val raw = """{"autoplay":true,"video":{"url":"../video/ch1.m3u8","quality":[{"url":"//cdn.example.com/1080.mp4","label":"1080P"}]}}"""
        val output = MediaContentNormalizer.normalize(
            Book(bookUrl = "book", name = "video", type = BookType.video),
            raw,
            "https://example.com/chapters/one/index.html",
            chapterUrl
        )
        val parsed = JsonParser.parseString(output).asJsonObject
        val video = parsed.getAsJsonObject("video")

        assertTrue(parsed.get("autoplay").asBoolean)
        assertEquals(
            "https://example.com/chapters/video/ch1.m3u8",
            video.get("url").asString
        )
        assertEquals(
            "https://cdn.example.com/1080.mp4",
            video.getAsJsonArray("quality")[0].asJsonObject.get("url").asString
        )
        assertEquals(
            "1080P",
            video.getAsJsonArray("quality")[0].asJsonObject.get("label").asString
        )
    }
}
