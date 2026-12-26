package com.htmake.reader.api.controller

import io.legado.app.data.entities.Book
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class SafePathSegmentTest {

    @Test
    fun `valid historical book directory names remain unchanged`() {
        assertEquals(
            "皇明_雨落未敢愁",
            SafePathSegment.forBook("皇明", "雨落未敢愁")
        )
    }

    @Test
    fun `unsafe book directory names become stable distinct safe segments`() {
        val special = SafePathSegment.forBook(
            "反射安全探针: B23 SAFE 7/7 blocked",
            "本地规则夹具"
        )
        val validLookalike = SafePathSegment.forBook(
            "反射安全探针_ B23 SAFE 7_7 blocked",
            "本地规则夹具"
        )

        assertTrue(SafePathSegment.isValid(special), special)
        assertTrue(special.length <= 120)
        assertEquals(
            special,
            SafePathSegment.forBook(
                "反射安全探针: B23 SAFE 7/7 blocked",
                "本地规则夹具"
            )
        )
        assertNotEquals(validLookalike, special)
        assertNotEquals(
            SafePathSegment.forBook("命名冲突:甲", "作者"),
            SafePathSegment.forBook("命名冲突?甲", "作者")
        )
    }

    @Test
    fun `reserved and overlong names stay valid without truncation collisions`() {
        listOf("CON", "CON.txt", "A. ").forEach { raw ->
            val segment = SafePathSegment.forStorage(raw)
            assertTrue(SafePathSegment.isValid(segment), "$raw -> $segment")
        }

        val long = "长".repeat(200) + ":甲"
        val first = SafePathSegment.forBook(long, "作者")
        val second = SafePathSegment.forBook("${long}乙", "作者")
        assertTrue(SafePathSegment.isValid(first))
        assertTrue(first.length <= 120)
        assertNotEquals(first, second)
    }

    @Test
    fun `Book getBookDir uses the same safe segment while preserving display name`() {
        val name = "命名:甲/乙"
        val author = "作者?"
        val book = Book(
            bookUrl = "https://example.test/book",
            originName = "book",
            name = name,
            author = author
        ).apply {
            setRootDir("/reader-root")
            setUserNameSpace("alice")
        }

        val directory = File(book.getBookDir())
        assertEquals(SafePathSegment.forBook(name, author), directory.name)
        assertTrue(SafePathSegment.isValid(directory.name))
        assertEquals(name, book.name)
        assertEquals(author, book.author)
    }
}
