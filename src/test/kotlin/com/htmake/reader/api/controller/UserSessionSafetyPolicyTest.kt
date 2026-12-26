package com.htmake.reader.api.controller

import com.htmake.reader.entity.User
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UserSessionSafetyPolicyTest {
    @Test
    fun `session fingerprint stays stable for the same credentials`() {
        val user = User(username = "alice", salt = "salty", password = "hash1")
        val fingerprint = UserSessionSafetyPolicy.sessionFingerprint(user)
        val sameUser = User(username = "alice", salt = "salty", password = "hash1")
        assertTrue(UserSessionSafetyPolicy.isSessionValid(sameUser, fingerprint))
    }

    @Test
    fun `password reset invalidates an existing session fingerprint`() {
        val before = User(username = "alice", salt = "old", password = "hash1")
        val fingerprint = UserSessionSafetyPolicy.sessionFingerprint(before)
        val reset = User(username = "alice", salt = "new", password = "hash2")
        assertFalse(UserSessionSafetyPolicy.isSessionValid(reset, fingerprint))
    }

    @Test
    fun `empty or foreign fingerprints are rejected`() {
        val user = User(username = "alice", salt = "salty", password = "hash1")
        assertFalse(UserSessionSafetyPolicy.isSessionValid(user, ""))
        assertFalse(UserSessionSafetyPolicy.isSessionValid(user, "bob:salty:hash1"))
    }

    @Test
    fun `default and current user are deletion protected`() {
        assertTrue(UserSessionSafetyPolicy.isDeletionProtected("default", "alice"))
        assertTrue(UserSessionSafetyPolicy.isDeletionProtected("alice", "alice"))
        assertFalse(UserSessionSafetyPolicy.isDeletionProtected("bob", "alice"))
    }

    @Test
    fun `deletion error distinguishes default current and mixed requests`() {
        assertNull(UserSessionSafetyPolicy.deletionError(listOf("bob", "carol"), "alice"))
        assertEquals("不能删除默认用户", UserSessionSafetyPolicy.deletionError(listOf("default"), "alice"))
        assertEquals("不能删除当前登录用户", UserSessionSafetyPolicy.deletionError(listOf("alice"), "alice"))
        assertEquals(
            "不能删除默认用户或当前登录用户",
            UserSessionSafetyPolicy.deletionError(listOf("default", "alice", "bob"), "alice")
        )
    }
}