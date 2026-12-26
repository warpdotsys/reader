package com.htmake.reader.license

import com.htmake.reader.config.AppConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LicensePolicyTest {

    @Test
    fun `effective limit combines user configuration and license cap`() {
        assertEquals(10, LicenseService.effectiveLimit(configured = 50, policyLimit = 10))
        assertEquals(5, LicenseService.effectiveLimit(configured = 5, policyLimit = 100))
        assertEquals(20, LicenseService.effectiveLimit(configured = 20, policyLimit = 0))
        assertEquals(0, LicenseService.effectiveLimit(configured = 0, policyLimit = 0))
    }

    @Test
    fun `multi user switch overrides the numeric user quota`() {
        val singleUser = LicenseDefaults.issuerPayload()
            .copy(features = LicenseDefaults.features() + ("multiUser" to false), userMaxLimit = 15)
        val multiUser = singleUser.copy(
            features = LicenseDefaults.features() + ("multiUser" to true),
            userMaxLimit = 7
        )

        assertEquals(1, LicenseService.userLimit(singleUser))
        assertEquals(7, LicenseService.userLimit(multiUser))
    }

    @Test
    fun `host allowlist supports exact wildcard and explicit port rules`() {
        val patterns = listOf("reader.example", "*.tenant.example:8443")

        assertTrue(LicenseService.hostAllowed(patterns, "reader.example"))
        assertTrue(LicenseService.hostAllowed(patterns, "READER.EXAMPLE:8080"))
        assertTrue(LicenseService.hostAllowed(patterns, "one.tenant.example:8443"))
        assertTrue(LicenseService.hostAllowed(listOf("[2001:db8::1]:8443"), "[2001:DB8::1]:8443"))
        assertFalse(LicenseService.hostAllowed(listOf("[2001:db8::1]:8443"), "[2001:DB8::1]:443"))
        assertFalse(LicenseService.hostAllowed(patterns, "one.tenant.example:443"))
        assertFalse(LicenseService.hostAllowed(patterns, "reader.example.evil.test"))
    }

    @Test
    fun `origin allowlist preserves explicit empty-list compatibility`() {
        val unrestricted = LicensePayload()
        val restricted = LicensePayload(
            allowedOrigins = listOf("https://reader.example", "https://*.tenant.example")
        )

        assertTrue(LicenseService.originAllowed(unrestricted, "https://any.example"))
        assertTrue(LicenseService.originAllowed(restricted, "https://reader.example/"))
        assertTrue(LicenseService.originAllowed(restricted, "https://one.tenant.example/"))
        assertFalse(LicenseService.originAllowed(restricted, "http://reader.example"))
        assertFalse(LicenseService.originAllowed(restricted, "https://reader.example.evil.test"))
    }

    @Test
    fun `ip allowlist supports exact matching and cidr ranges`() {
        val policy = LicensePayload(
            allowedIps = listOf("127.0.0.1", "10.20.0.0/16", "2001:db8::/32")
        )

        assertTrue(LicenseService.ipAllowed(policy, "127.0.0.1"))
        assertTrue(LicenseService.ipAllowed(policy, "10.20.4.5"))
        assertTrue(LicenseService.ipAllowed(policy, "2001:db8::1"))
        assertFalse(LicenseService.ipAllowed(policy, "10.21.4.5"))
        assertFalse(LicenseService.ipAllowed(policy, null))
    }

    @Test
    fun `license password floor can only tighten deployment policy`() {
        val policy = LicensePayload(minPasswordLength = 12)
        val deployment = AppConfig().apply { minUserPasswordLength = 14 }

        assertEquals(12, LicenseService.effectiveMinPasswordLength(policy, null))
        assertEquals(14, LicenseService.effectiveMinPasswordLength(policy, deployment))
        assertEquals(8, LicenseService.effectiveMinPasswordLength(LicensePayload(minPasswordLength = 2), null))
    }

    @Test
    fun `upload limit uses absolute bytes and zero means no license cap`() {
        val twoMegabytes = LicensePayload(maxUploadSizeMb = 2)

        assertFalse(LicenseService.uploadLimitExceeded(twoMegabytes, 2L * 1024L * 1024L))
        assertTrue(LicenseService.uploadLimitExceeded(twoMegabytes, 2L * 1024L * 1024L + 1L))
        assertFalse(LicenseService.uploadLimitExceeded(twoMegabytes.copy(maxUploadSizeMb = 0), Long.MAX_VALUE))
    }
}
