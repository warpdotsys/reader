package com.htmake.reader.api.controller

import com.htmake.reader.entity.User

internal object UserSessionSafetyPolicy {
    const val DEFAULT_USERNAME = "default"

    fun sessionFingerprint(user: User): String {
        return listOf(user.username, user.salt, user.password).joinToString(":")
    }

    fun isSessionValid(user: User, fingerprint: String): Boolean {
        if (fingerprint.isEmpty()) return false
        return fingerprint == sessionFingerprint(user)
    }

    fun isDeletionProtected(username: String, currentUsername: String): Boolean {
        return username == DEFAULT_USERNAME ||
            (currentUsername.isNotEmpty() && username == currentUsername)
    }

    fun deletionError(requested: Collection<String>, currentUsername: String): String? {
        val protected = requested.filter { isDeletionProtected(it, currentUsername) }.toSet()
        return when {
            DEFAULT_USERNAME in protected && currentUsername.isNotEmpty() && currentUsername in protected ->
                "不能删除默认用户或当前登录用户"
            DEFAULT_USERNAME in protected -> "不能删除默认用户"
            currentUsername.isNotEmpty() && currentUsername in protected -> "不能删除当前登录用户"
            else -> null
        }
    }
}