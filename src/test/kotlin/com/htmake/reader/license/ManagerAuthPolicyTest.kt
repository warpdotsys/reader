package com.htmake.reader.license

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManagerAuthPolicyTest {
    @Test
    fun `secure false keeps legacy open behavior`() {
        assertTrue(ManagerAuthPolicy.verify(false, "", null))
        assertTrue(ManagerAuthPolicy.verify(false, "", ""))
        assertTrue(ManagerAuthPolicy.verify(false, "configured", "anything"))
    }

    @Test
    fun `secure true fails closed when manager key is not configured`() {
        assertFalse(ManagerAuthPolicy.verify(true, "", null))
        assertFalse(ManagerAuthPolicy.verify(true, "", ""))
        assertFalse(ManagerAuthPolicy.verify(true, "", "anything"))
    }

    @Test
    fun `secure true accepts only the exact non-empty manager key`() {
        val expected = "Qa9-管理密码-2026"
        assertFalse(ManagerAuthPolicy.verify(true, expected, null))
        assertFalse(ManagerAuthPolicy.verify(true, expected, ""))
        assertFalse(ManagerAuthPolicy.verify(true, expected, "qa9-管理密码-2026"))
        assertFalse(ManagerAuthPolicy.verify(true, expected, "Qa9-管理密码-2026 "))
        assertTrue(ManagerAuthPolicy.verify(true, expected, expected))
    }
}
