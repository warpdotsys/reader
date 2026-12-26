package com.htmake.reader.api.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BookConfigPatchPolicyTest {

    @Test
    fun `pdf width update remains compatible and split flag is optional`() {
        val parsed = BookConfigPatchPolicy.parse(
            mapOf("bookUrl" to "/book/1", "pdfImageWidth" to 1200)
        )

        assertNull(parsed.error)
        assertEquals(1200f, parsed.patch?.pdfImageWidth)
        assertNull(parsed.patch?.splitLongChapter)
        assertFalse(parsed.patch!!.isEmpty)
    }

    @Test
    fun `split flag can be updated without pdf width using json or query values`() {
        val jsonParsed = BookConfigPatchPolicy.parse(mapOf("splitLongChapter" to false))
        assertNull(jsonParsed.error)
        assertNull(jsonParsed.patch?.pdfImageWidth)
        assertEquals(false, jsonParsed.patch?.splitLongChapter)

        val queryParsed = BookConfigPatchPolicy.parse(mapOf("splitLongChapter" to "TRUE"))
        assertNull(queryParsed.error)
        assertEquals(true, queryParsed.patch?.splitLongChapter)
    }

    @Test
    fun `reverse toc is an independent sparse boolean update`() {
        val enabled = BookConfigPatchPolicy.parse(
            mapOf("reverseToc" to true, "openCredits" to 10)
        )
        assertNull(enabled.error)
        assertEquals(true, enabled.patch?.reverseToc)
        assertEquals(10, enabled.patch?.openCredits)
        assertNull(enabled.patch?.splitLongChapter)

        val queryParsed = BookConfigPatchPolicy.parse(mapOf("reverseToc" to "0"))
        assertNull(queryParsed.error)
        assertEquals(false, queryParsed.patch?.reverseToc)
        assertFalse(queryParsed.patch!!.isEmpty)

        assertEquals(
            BookConfigPatchPolicy.REVERSE_TOC_ERROR,
            BookConfigPatchPolicy.parse(mapOf("reverseToc" to "maybe")).error
        )
        assertEquals(
            BookConfigPatchPolicy.REVERSE_TOC_ERROR,
            BookConfigPatchPolicy.parse(mapOf("reverseToc" to 2)).error
        )
    }

    @Test
    fun `both fields can be updated together`() {
        val parsed = BookConfigPatchPolicy.parse(
            mapOf("pdfImageWidth" to "850", "splitLongChapter" to "0")
        )

        assertNull(parsed.error)
        assertEquals(850f, parsed.patch?.pdfImageWidth)
        assertEquals(false, parsed.patch?.splitLongChapter)
    }

    @Test
    fun `missing or explicitly null fields report parameter error`() {
        assertEquals(
            BookConfigPatchPolicy.EMPTY_ERROR,
            BookConfigPatchPolicy.parse(emptyMap()).error
        )
        assertEquals(
            BookConfigPatchPolicy.EMPTY_ERROR,
            BookConfigPatchPolicy.parse(
                mapOf("pdfImageWidth" to null, "splitLongChapter" to null)
            ).error
        )
    }

    @Test
    fun `invalid values are rejected per field`() {
        assertEquals(
            BookConfigPatchPolicy.PDF_WIDTH_ERROR,
            BookConfigPatchPolicy.parse(mapOf("pdfImageWidth" to 0)).error
        )
        assertEquals(
            BookConfigPatchPolicy.PDF_WIDTH_ERROR,
            BookConfigPatchPolicy.parse(mapOf("pdfImageWidth" to "wide")).error
        )
        assertEquals(
            BookConfigPatchPolicy.SPLIT_LONG_CHAPTER_ERROR,
            BookConfigPatchPolicy.parse(mapOf("splitLongChapter" to "maybe")).error
        )
    }

    @Test
    fun `pdf width normalization keeps the legacy default for invalid legacy values`() {
        assertTrue(BookConfigPatchPolicy.isAllowedPdfImageWidth(800f))
        assertFalse(BookConfigPatchPolicy.isAllowedPdfImageWidth(63f))
        assertFalse(BookConfigPatchPolicy.isAllowedPdfImageWidth(Float.NaN))
        assertEquals(800f, BookConfigPatchPolicy.normalizePdfImageWidth(0f))
        assertEquals(1600f, BookConfigPatchPolicy.normalizePdfImageWidth(1600f))
    }

    @Test
    fun `media playback fields accept sparse json or query updates`() {
        val parsed = BookConfigPatchPolicy.parse(
            mapOf(
                "openCredits" to 15,
                "closeCredits" to "20",
                "playMode" to "3",
                "playSpeed" to "1.75"
            )
        )

        assertNull(parsed.error)
        assertEquals(15, parsed.patch?.openCredits)
        assertEquals(20, parsed.patch?.closeCredits)
        assertEquals(3, parsed.patch?.playMode)
        assertEquals(1.75f, parsed.patch?.playSpeed)
        assertNull(parsed.patch?.pdfImageWidth)
        assertNull(parsed.patch?.splitLongChapter)
    }

    @Test
    fun `media playback fields reject invalid values individually`() {
        assertEquals(
            BookConfigPatchPolicy.PLAY_MODE_ERROR,
            BookConfigPatchPolicy.parse(mapOf("playMode" to 4)).error
        )
        assertEquals(
            BookConfigPatchPolicy.PLAY_MODE_ERROR,
            BookConfigPatchPolicy.parse(mapOf("playMode" to 1.5)).error
        )
        assertEquals(
            BookConfigPatchPolicy.PLAY_SPEED_ERROR,
            BookConfigPatchPolicy.parse(mapOf("playSpeed" to 0.49)).error
        )
        assertEquals(
            BookConfigPatchPolicy.PLAY_SPEED_ERROR,
            BookConfigPatchPolicy.parse(mapOf("playSpeed" to "NaN")).error
        )
        assertEquals(
            BookConfigPatchPolicy.OPEN_CREDITS_ERROR,
            BookConfigPatchPolicy.parse(mapOf("openCredits" to 181)).error
        )
        assertEquals(
            BookConfigPatchPolicy.CLOSE_CREDITS_ERROR,
            BookConfigPatchPolicy.parse(mapOf("closeCredits" to -1)).error
        )
    }

    @Test
    fun `media playback fields allow inclusive boundaries`() {
        val minimum = BookConfigPatchPolicy.parse(
            mapOf(
                "openCredits" to 0,
                "closeCredits" to 0,
                "playMode" to 0,
                "playSpeed" to 0.5
            )
        )
        val maximum = BookConfigPatchPolicy.parse(
            mapOf(
                "openCredits" to 180,
                "closeCredits" to 180,
                "playMode" to 3,
                "playSpeed" to 3.0
            )
        )

        assertNull(minimum.error)
        assertNull(maximum.error)
        assertEquals(0.5f, minimum.patch?.playSpeed)
        assertEquals(180, maximum.patch?.openCredits)
        assertEquals(180, maximum.patch?.closeCredits)
    }

    @Test
    fun `epub delTag mask is validated and accepted as a sparse update`() {
        val parsed = BookConfigPatchPolicy.parse(mapOf("delTag" to 6))
        assertNull(parsed.error)
        assertEquals(6L, parsed.patch?.delTag)
        assertFalse(parsed.patch!!.isEmpty)

        assertEquals(
            BookConfigPatchPolicy.DEL_TAG_ERROR,
            BookConfigPatchPolicy.parse(mapOf("delTag" to -1)).error
        )
        assertEquals(
            BookConfigPatchPolicy.DEL_TAG_ERROR,
            BookConfigPatchPolicy.parse(mapOf("delTag" to "abc")).error
        )
        assertEquals(
            BookConfigPatchPolicy.DEL_TAG_ERROR,
            BookConfigPatchPolicy.parse(mapOf("delTag" to 1.5)).error
        )
        assertEquals(
            BookConfigPatchPolicy.DEL_TAG_ERROR,
            BookConfigPatchPolicy.parse(mapOf("delTag" to 0x1_0000_0000L)).error
        )
    }
}
