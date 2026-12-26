package com.htmake.reader.api.controller

import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShelfDeletePolicyTest {

    @Test
    fun `request entries use their own author for name and author matching`() {
        val request = JsonArray().add(
            JsonObject()
                .put("name", "Beta")
                .put("author", "Author B")
                .put("bookUrl", "https://example.test/b")
        )
        val index = buildBookDeleteIndex(request)

        assertTrue(
            isBookInDeleteIndex(
                JsonObject()
                    .put("name", "Beta")
                    .put("author", "Author B")
                    .put("bookUrl", "https://example.test/other"),
                index
            )
        )
        assertFalse(
            isBookInDeleteIndex(
                JsonObject()
                    .put("name", "Beta")
                    .put("author", "Author A")
                    .put("bookUrl", "https://example.test/other"),
                index
            )
        )
    }

    @Test
    fun `url matching works when request entries omit name and author`() {
        val request = JsonArray().add(
            JsonObject().put("bookUrl", "https://example.test/book")
        )
        val index = buildBookDeleteIndex(request)

        assertTrue(
            isBookInDeleteIndex(
                JsonObject()
                    .put("bookUrl", "https://example.test/book")
                    .put("name", "Different title")
                    .put("author", "Different author"),
                index
            )
        )
    }

    @Test
    fun `index construction does not depend on shelf array length`() {
        val request = JsonArray()
        repeat(50) { i ->
            request.add(
                JsonObject()
                    .put("name", "Book $i")
                    .put("author", "Author $i")
                    .put("bookUrl", "https://example.test/$i")
            )
        }

        val index = buildBookDeleteIndex(request)
        assertTrue(isBookInDeleteIndex(request.getJsonObject(49), index))
        assertEquals(100, index.size)
    }

    @Test
    fun `structured name and author key cannot collide on underscores`() {
        val request = JsonArray()
            .add(JsonObject().put("name", "a_b").put("author", "c"))
            .add(JsonObject().put("name", "a").put("author", "b_c"))
        val index = buildBookDeleteIndex(request)

        assertEquals(2, index.nameAuthors.size)
        assertTrue(
            isBookInDeleteIndex(
                JsonObject().put("name", "a_b").put("author", "c"),
                index
            )
        )
        assertTrue(
            isBookInDeleteIndex(
                JsonObject().put("name", "a").put("author", "b_c"),
                index
            )
        )
        assertFalse(
            isBookInDeleteIndex(
                JsonObject().put("name", "a_b").put("author", "b_c"),
                index
            )
        )
    }

    @Test
    fun `entries without identifying fields never create wildcard matches`() {
        val index = buildBookDeleteIndex(JsonArray().add(JsonObject()))

        assertTrue(index.isEmpty)
        assertFalse(isBookInDeleteIndex(JsonObject(), index))
        assertFalse(
            isBookInDeleteIndex(
                JsonObject().put("name", "Any book").put("author", ""),
                index
            )
        )
    }
}
