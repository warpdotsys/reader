package com.htmake.reader.api.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class MongoBackupLayoutTest {

    @TempDir
    lateinit var tempDir: Path

    private val fileNames = listOf(
        "bookSource.json",
        "bookshelf.json",
        "userConfig.json"
    )

    @Test
    fun `snapshot uses exact json paths and ignores doubled extension leftovers`() {
        val root = tempDir.toFile()
        val defaultDir = File(root, "data/default").apply { mkdirs() }
        File(defaultDir, "bookshelf.json").writeText("""{"books":1}""")
        File(defaultDir, "bookshelf.json.json").writeText("""{"wrong":1}""")
        File(defaultDir, "bookSource.json").writeText("""[{"bookSourceUrl":"x"}]""")
        File(root, "data/users.json").writeText("""{"alice":{}}""")

        val snapshot = MongoBackupLayout(root, fileNames).collectSnapshot(listOf("default"))

        assertEquals(
            setOf(
                "data/default/bookshelf.json",
                "data/default/bookSource.json",
                "data/users.json"
            ),
            snapshot.keys
        )
        assertEquals("""{"books":1}""", snapshot["data/default/bookshelf.json"])
        assertEquals("""{"alice":{}}""", snapshot["data/users.json"])
        assertFalse(snapshot.containsKey("data/default/bookshelf.json.json"))
    }

    @Test
    fun `snapshot rejects namespaces that can escape the storage data directory`() {
        val root = tempDir.toFile()
        val escaped = File(root, "data/escape").apply { mkdirs() }
        File(escaped, "bookshelf.json").writeText("""{"escaped":true}""")

        val layout = MongoBackupLayout(root, listOf("bookshelf.json"))
        val snapshot = layout.collectSnapshot(listOf("..", ".", "escape/..", "../escape"))

        assertTrue(snapshot.isEmpty())
        assertTrue(layout.isSafeNamespace("default"))
        assertTrue(layout.isSafeNamespace("reader_1"))
        assertFalse(layout.isSafeNamespace("../escape"))
        assertFalse(layout.isSafeNamespace("a/b"))
        assertFalse(layout.isSafeNamespace("a\\b"))
        assertFalse(layout.isSafeNamespace(""))
        assertFalse(layout.isSafeNamespace("reader:stream"))
        assertFalse(layout.isSafeNamespace("NUL"))
        assertFalse(layout.isSafeNamespace("COM1.data"))
        assertFalse(layout.isSafeNamespace("reader."))
        assertFalse(layout.isSafeNamespace("reader "))
    }

    @Test
    fun `restore targets and mongo keys match the storage contract`() {
        val root = tempDir.toFile()
        val layout = MongoBackupLayout(root, fileNames)

        assertEquals(
            File(root, "data/default/bookshelf.json").canonicalPath,
            layout.namespaceDataFile("default", "bookshelf.json").canonicalPath
        )
        assertEquals(
            File(root, "data/users.json").canonicalPath,
            layout.usersDataFile().canonicalPath
        )
        assertEquals(
            "data/default/bookshelf.json",
            layout.namespaceMongoPath("default", "bookshelf.json")
        )
        assertEquals("data/users.json", layout.usersMongoPath())
    }
}
