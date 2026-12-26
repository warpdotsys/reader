package com.htmake.reader.api.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContiguousIndexWatermarkTest {
    @Test
    fun `out of order progress never skips an unfinished source`() {
        val watermark = ContiguousIndexWatermark(-1)

        watermark.markCompleted(2)
        assertEquals(-1, watermark.value())

        watermark.markCompleted(0)
        assertEquals(0, watermark.value())

        watermark.markCompleted(1)
        assertEquals(2, watermark.value())
    }

    @Test
    fun `duplicate and stale completions remain idempotent`() {
        val watermark = ContiguousIndexWatermark(4)

        watermark.markCompleted(3)
        watermark.markCompleted(5)
        watermark.markCompleted(5)
        assertEquals(5, watermark.value())

        watermark.markCompleted(4)
        assertEquals(5, watermark.value())

        watermark.markCompleted(6)
        watermark.markCompleted(7)
        assertEquals(7, watermark.value())
    }
}
