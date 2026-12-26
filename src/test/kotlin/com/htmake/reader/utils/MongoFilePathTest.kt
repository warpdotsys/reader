package com.htmake.reader.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MongoFilePathTest {

    @Test
    fun `normalizes Windows separators and leading separators to one canonical Mongo key`() {
        assertEquals(
            "data/default/txtTocRule.json",
            normalizeMongoFilePath("""\\data\default\txtTocRule.json""")
        )
        assertEquals(
            "data/default/txtTocRule.json",
            normalizeMongoFilePath("/data/default/txtTocRule.json")
        )
        assertEquals(
            "data/default/txtTocRule.json",
            normalizeMongoFilePath("data/default/txtTocRule.json")
        )
    }

    @Test
    fun `candidates canonicalize first and still read legacy keys with either separator`() {
        val candidates = mongoFilePathCandidates("""data\admin\bookmark.json""")

        assertEquals("data/admin/bookmark.json", candidates.first())
        assertTrue("""data\admin\bookmark.json""" in candidates)
        assertEquals(candidates.size, candidates.toSet().size)
    }

    @Test
    fun `empty normalized paths produce no Mongo key candidates`() {
        assertTrue(mongoFilePathCandidates("").isEmpty())
        assertTrue(mongoFilePathCandidates("///").isEmpty())
        assertTrue(mongoFilePathCandidates("\\\\").isEmpty())
    }
}
