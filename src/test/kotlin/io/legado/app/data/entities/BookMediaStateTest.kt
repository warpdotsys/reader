package io.legado.app.data.entities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import io.vertx.core.json.JsonObject

class BookMediaStateTest {

    @Test
    fun `reverseToc persists only in readConfig across vertx json roundtrips`() {
        val book = Book(
            bookUrl = "https://example.test/reverse",
            tocUrl = "https://example.test/toc",
            name = "反序书",
            author = "作者",
            readConfig = Book.ReadConfig(reverseToc = true)
        )

        val json = JsonObject.mapFrom(book)
        assertFalse(json.containsKey("reverseToc"))
        assertEquals(true, json.getJsonObject("readConfig")?.getBoolean("reverseToc"))
        val nestedOnly = JsonObject(
            """{"bookUrl":"https://example.test/nested","name":"反序书","readConfig":{"reverseToc":true}}"""
        ).mapTo(Book::class.java)
        assertTrue(nestedOnly.getReverseToc())

        val legacy = JsonObject(
            """{"bookUrl":"https://example.test/legacy","name":"旧反序书","readConfig":{"reverseToc":true},"reverseToc":false}"""
        ).mapTo(Book::class.java)
        assertTrue(legacy.getReverseToc())
    }

    @Test
    fun `legacy book json keeps media defaults without new fields`() {
        val book = Book.fromJson(
            """
            {
              "bookUrl": "https://example.test/audio",
              "tocUrl": "https://example.test/toc",
              "name": "旧音频书",
              "author": "作者",
              "type": 1,
              "readConfig": {
                "splitLongChapter": true,
                "pdfImageWidth": 900
              }
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals(0, book.durVolumeIndex)
        assertEquals(0, book.chapterInVolumeIndex)
        val config = book.readConfig
        assertNotNull(config)
        assertEquals(0, config!!.openCredits)
        assertEquals(0, config.closeCredits)
        assertEquals(0, config.playMode)
        assertEquals(1f, config.playSpeed)
        assertTrue(config.splitLongChapter)
        assertEquals(900f, config.pdfImageWidth)
    }

    @Test
    fun `media progress and read config survive json parsing and converter roundtrip`() {
        val original = Book.fromJson(
            """
            {
              "bookUrl": "https://example.test/video",
              "tocUrl": "https://example.test/toc",
              "name": "视频书",
              "author": "作者",
              "type": 4,
              "durChapterIndex": 12,
              "durChapterPos": 9876,
              "durVolumeIndex": 2,
              "chapterInVolumeIndex": 5,
              "readConfig": {
                "openCredits": 15,
                "closeCredits": 20,
                "playMode": 2,
                "playSpeed": 1.75
              }
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals(2, original.durVolumeIndex)
        assertEquals(5, original.chapterInVolumeIndex)
        assertEquals(15, original.getOpenCredits())
        assertEquals(20, original.getCloseCredits())
        assertEquals(2, original.getPlayMode())
        assertEquals(1.75f, original.getPlaySpeed())

        val converters = Book.Converters()
        val json = converters.readConfigToString(original.readConfig)
        val restored = converters.stringToReadConfig(json).getOrThrow()
        assertNotNull(restored)
        assertEquals(15, restored!!.openCredits)
        assertEquals(20, restored.closeCredits)
        assertEquals(2, restored.playMode)
        assertEquals(1.75f, restored.playSpeed)
    }

    @Test
    fun `malformed legacy media config is clamped to safe playback bounds`() {
        val book = Book.fromJson(
            """
            {
              "bookUrl": "https://example.test/book",
              "tocUrl": "https://example.test/toc",
              "name": "异常配置",
              "author": "作者",
              "durVolumeIndex": -8,
              "chapterInVolumeIndex": -3,
              "readConfig": {
                "openCredits": 999,
                "closeCredits": -4,
                "playMode": 99,
                "playSpeed": 7.5
              }
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals(0, book.durVolumeIndex)
        assertEquals(0, book.chapterInVolumeIndex)
        assertEquals(180, book.getOpenCredits())
        assertEquals(0, book.getCloseCredits())
        assertEquals(3, book.getPlayMode())
        assertEquals(3f, book.getPlaySpeed())
    }

    @Test
    fun `chapter media variables survive vertx json persistence`() {
        val chapter = BookChapter(index = 3, title = "带歌词章节").apply {
            putVariable("lyric", "[00:01.00]测试歌词")
            putVariable("danmaku", "<d p=\"1,1,25,16777215,0,0,0,0\">测试弹幕</d>")
        }

        val json = JsonObject.mapFrom(chapter)
        val variableJson = json.getString("variable", "")
        assertTrue(variableJson.contains("\"lyric\""), json.encode())
        assertTrue(variableJson.contains("[00:01.00]测试歌词"), json.encode())
        val restored = json.mapTo(BookChapter::class.java)
        assertEquals("[00:01.00]测试歌词", restored.variableMap["lyric"])
        assertTrue(restored.variableMap["danmaku"].orEmpty().contains("测试弹幕"))
    }

    @Test
    fun `update and read errors survive manual and vertx json roundtrips`() {
        val parsed = Book.fromJson(
            """
            {
              "bookUrl": "https://example.test/error-book",
              "tocUrl": "https://example.test/toc",
              "name": "错误态书",
              "author": "作者",
              "isInShelf": true,
              "lastCheckError": "目录更新超时",
              "lastReadError": "正文来源暂时不可用"
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals("目录更新超时", parsed.lastCheckError)
        assertEquals("正文来源暂时不可用", parsed.lastReadError)

        val restored = Book.fromJson(JsonObject.mapFrom(parsed).encode()).getOrThrow()
        assertEquals("目录更新超时", restored.lastCheckError)
        assertEquals("正文来源暂时不可用", restored.lastReadError)
    }
}
