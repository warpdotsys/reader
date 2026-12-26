package com.htmake.reader.utils

import io.vertx.core.json.JsonObject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class BookSourceProjectionTest {

    @Test
    fun `simple projection preserves enabled as a boolean and keeps explore presence separate`(
        @TempDir tempDir: Path
    ) {
        val file = tempDir.resolve("bookSource.json").toFile()
        file.writeText(
            """
            [
              {
                "bookSourceUrl": "https://example.test/enabled",
                "bookSourceName": "Enabled",
                "bookSourceGroup": "g",
                "exploreUrl": "https://example.test/explore",
                "enabled": true,
                "ruleSearch": {"bookList": "li"}
              },
              {
                "bookSourceUrl": "https://example.test/disabled",
                "bookSourceName": "Disabled",
                "bookSourceGroup": "g",
                "exploreUrl": "",
                "enabled": false,
                "ruleSearch": {"bookList": "li"}
              },
              {
                "bookSourceUrl": "https://example.test/legacy",
                "bookSourceName": "Legacy",
                "bookSourceGroup": "g"
              }
            ]
            """.trimIndent()
        )

        val projected = parseJsonStringList(
            file,
            fields = setOf("bookSourceGroup", "bookSourceName", "bookSourceUrl"),
            checkNotEmpty = setOf("exploreUrl"),
            booleanFields = setOf("enabled")
        )!!

        val first = JsonObject(projected.getString(0))
        val second = JsonObject(projected.getString(1))
        val third = JsonObject(projected.getString(2))
        assertTrue(first.getBoolean("enabled"))
        assertTrue(first.getBoolean("exploreUrl"))
        assertFalse(second.getBoolean("enabled"))
        assertFalse(second.getBoolean("exploreUrl"))
        assertFalse(third.containsKey("enabled"))
        assertFalse(first.containsKey("ruleSearch"))
    }
}
