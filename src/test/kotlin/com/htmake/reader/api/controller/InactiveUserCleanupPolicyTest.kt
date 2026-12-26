package com.htmake.reader.api.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class InactiveUserCleanupPolicyTest {

    @Test
    fun `non-positive retention days are rejected while positive values pass`() {
        assertEquals(
            InactiveUserCleanupPolicy.INVALID_DAYS_MESSAGE,
            InactiveUserCleanupPolicy.validationError(0),
        )
        assertEquals(
            InactiveUserCleanupPolicy.INVALID_DAYS_MESSAGE,
            InactiveUserCleanupPolicy.validationError(-30),
        )
        assertNull(InactiveUserCleanupPolicy.validationError(1))
        assertNull(InactiveUserCleanupPolicy.validationError(Int.MAX_VALUE))
    }

    @Test
    fun `cutoff uses exact whole-day arithmetic and refuses invalid days`() {
        val now = 1_800_000_000_000L
        assertEquals(now - 86_400_000L, InactiveUserCleanupPolicy.cutoffMillis(now, 1))
        assertEquals(now - 30L * 86_400_000L, InactiveUserCleanupPolicy.cutoffMillis(now, 30))
        assertThrows(IllegalArgumentException::class.java) {
            InactiveUserCleanupPolicy.cutoffMillis(now, 0)
        }
    }
}
