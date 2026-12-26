package com.htmake.reader.license

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LicenseFieldPolicyTest {

    @Test
    fun `new user defaults are clamped to license ceiling while explicit overflow is rejected`() {
        val clamped = DefaultUserPolicy.resolveLimit(
            requested = null,
            defaultValue = 200,
            licenseMax = 50
        )
        assertEquals(UserLimitDecision.Allowed(50), clamped)

        val explicit = DefaultUserPolicy.resolveLimit(
            requested = 80,
            defaultValue = 200,
            licenseMax = 50
        )
        assertEquals(UserLimitDecision.Rejected(50), explicit)

        assertEquals(
            UserLimitDecision.Allowed(20),
            DefaultUserPolicy.resolveLimit(requested = 20, defaultValue = 200, licenseMax = 50)
        )
        assertEquals(
            UserLimitDecision.Allowed(200),
            DefaultUserPolicy.resolveLimit(requested = null, defaultValue = 200, licenseMax = 0)
        )
    }

    @Test
    fun `rss quota follows rssSourceLimit instead of the separate book source quota`() {
        val policy = LicensePayload(
            userBookSourceLimit = 100,
            rssSourceLimit = 500
        )

        assertEquals(500, RssSourcePolicy.effectiveLimit(policy))
        assertFalse(RssSourcePolicy.quotaReached(499, RssSourcePolicy.effectiveLimit(policy)))
        assertTrue(RssSourcePolicy.quotaReached(500, RssSourcePolicy.effectiveLimit(policy)))
        assertFalse(RssSourcePolicy.quotaReached(500, 0))
    }

    @Test
    fun `rss feature switch gates both source management and article reading`() {
        val disabled = LicensePayload(
            features = LicenseDefaults.features() + ("rssSource" to false)
        )
        val enabled = LicensePayload(features = LicenseDefaults.features())

        assertFalse(RssSourcePolicy.featureEnabled(disabled))
        assertTrue(RssSourcePolicy.featureEnabled(enabled))
    }

    @Test
    fun `local book switch also gates reading already shelved local books`() {
        val disabled = LicensePayload(
            features = LicenseDefaults.features() + ("localBook" to false)
        )
        val enabled = LicensePayload(features = LicenseDefaults.features())

        assertFalse(LocalBookPolicy.featureEnabled(disabled))
        assertTrue(LocalBookPolicy.featureEnabled(enabled))
    }
}
