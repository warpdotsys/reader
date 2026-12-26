package com.htmake.reader.license

import java.security.MessageDigest

/**
 * 管理密码校验策略：
 * - 未开启 secure 时保持原有开放行为；
 * - secure=true 但未配置管理密码时失败关闭；
 * - 配置了管理密码时使用常量时间比较。
 */
object ManagerAuthPolicy {
    fun verify(secure: Boolean, expectedKey: String, providedKey: String?): Boolean {
        if (!secure) return true
        if (expectedKey.isEmpty() || providedKey.isNullOrEmpty()) return false
        return MessageDigest.isEqual(
            providedKey.toByteArray(Charsets.UTF_8),
            expectedKey.toByteArray(Charsets.UTF_8)
        )
    }
}
