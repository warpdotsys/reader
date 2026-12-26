package com.htmake.reader.license

internal object RssSourcePolicy {
    fun featureEnabled(policy: LicensePayload): Boolean = policy.feature("rssSource")

    fun effectiveLimit(policy: LicensePayload): Int = policy.rssSourceLimit

    fun quotaReached(existingCount: Int, limit: Int): Boolean =
        limit > 0 && existingCount >= limit
}
