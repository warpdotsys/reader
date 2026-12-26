package com.htmake.reader.license

import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LicenseTokenIpRuleTest {

    @Test
    fun `allowedIps parser accepts strict IPv4 IPv6 and CIDR forms`() {
        val rules = listOf(
            "127.0.0.1",
            "10.20.0.0/16",
            "0.0.0.0/0",
            "255.255.255.255/32",
            "::",
            "::1",
            "2001:db8::/32",
            "ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff/128",
            "::ffff:192.0.2.1",
            "::ffff:192.0.2.1/128"
        )

        assertEquals(rules, parseAllowedIps(*rules.toTypedArray()))
        assertEquals(listOf("*"), parseAllowedIps("*"))
    }

    @Test
    fun `allowedIps parser rejects malformed addresses and invalid prefixes`() {
        val invalid = listOf(
            "999.1.1.1",
            "01.2.3.4",
            "127.1",
            "1.2.3",
            "1.2.3.4.5",
            "1.2.3.4/33",
            "1.2.3.4/-1",
            "1.2.3.4/abc",
            "1.2.3.4/",
            "1.2.3.4/24/1",
            "1:2:3:4:5:6:7",
            "1:2:3:4:5:6:7:8:9",
            "1::2::3",
            ":::1",
            "2001:db8::/129",
            "2001:db8::/abc",
            "::ffff:999.1.1.1",
            "::ffff:192.168.001.001",
            "::ffff:192.0.2.1/129"
        )

        invalid.forEach { rule ->
            assertThrows(
                LicenseFormatException::class.java,
                { parseAllowedIps(rule) },
                "expected invalid allowedIps rule to be rejected: $rule"
            )
        }
        assertThrows(LicenseFormatException::class.java) {
            parseAllowedIps("*", "127.0.0.1")
        }
    }

    @Test
    fun `CIDR matching applies the declared netmask to host bits`() {
        val policy = LicensePayload(
            allowedIps = listOf("192.0.2.10/24", "2001:db8:abcd::1/48")
        )

        assertTrue(LicenseService.ipAllowed(policy, "192.0.2.200"))
        assertFalse(LicenseService.ipAllowed(policy, "192.0.3.1"))
        assertTrue(LicenseService.ipAllowed(policy, "2001:db8:abcd:ffff::1"))
        assertFalse(LicenseService.ipAllowed(policy, "2001:db8:abce::1"))
    }

    @Test
    fun `minClientVersion suffix handling does not drop the last numeric segment`() {
        assertFalse(LicenseService.clientVersionAtLeast("3.2.29", "3.2.30+hotfix"))
        assertFalse(LicenseService.clientVersionAtLeast("3.2.29", "3.2.30-beta"))
        assertTrue(LicenseService.clientVersionAtLeast("3.2.30+local", "3.2.30"))
        assertTrue(LicenseService.clientVersionAtLeast("3.2.30-beta", "3.2.30"))
        assertTrue(LicenseService.clientVersionAtLeast("3.2", "3.2.0+meta"))
    }

    private fun parseAllowedIps(vararg rules: String): List<String> {
        val array = JsonArray()
        rules.forEach(array::add)
        val payload = JsonObject()
            .put("id", "test-license")
            .put("issuedAt", 1L)
            .put("deviceKeys", JsonArray().add("*"))
            .put("allowedIps", array)
        return LicensePayloadParser.parse(payload).allowedIps
    }
}
