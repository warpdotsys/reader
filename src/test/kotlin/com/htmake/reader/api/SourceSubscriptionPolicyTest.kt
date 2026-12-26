package com.htmake.reader.api

import com.htmake.reader.license.LicenseDefaults
import com.htmake.reader.license.LicensePayload
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceSubscriptionPolicyTest {

    private fun policy(
        bookSource: Boolean = true,
        manual: Boolean = true,
        automatic: Boolean = true
    ): LicensePayload = LicensePayload(
        features = LicenseDefaults.features() + mapOf(
            "bookSource" to bookSource,
            "bookSourceSubscription" to manual,
            "autoSourceSubUpdate" to automatic
        )
    )

    @Test
    fun `manual import and scheduled refresh require the full subscription feature chain`() {
        assertTrue(SourceSubscriptionPolicy.manualImportEnabled(policy()))
        assertTrue(SourceSubscriptionPolicy.scheduledUpdateEnabled(policy()))

        assertFalse(SourceSubscriptionPolicy.manualImportEnabled(policy(manual = false)))
        assertFalse(SourceSubscriptionPolicy.scheduledUpdateEnabled(policy(manual = false)))

        assertFalse(SourceSubscriptionPolicy.manualImportEnabled(policy(bookSource = false)))
        assertFalse(SourceSubscriptionPolicy.scheduledUpdateEnabled(policy(bookSource = false)))

        assertTrue(SourceSubscriptionPolicy.manualImportEnabled(policy(automatic = false)))
        assertFalse(SourceSubscriptionPolicy.scheduledUpdateEnabled(policy(automatic = false)))
    }
}
