package com.htmake.reader.api

import com.htmake.reader.license.LicensePayload

/**
 * Remote book-source subscriptions require the book-source feature as their
 * base capability. Scheduled refreshes are a subset of remote subscriptions
 * and additionally require autoSourceSubUpdate.
 */
internal object SourceSubscriptionPolicy {
    fun manualImportEnabled(policy: LicensePayload): Boolean =
        policy.feature("bookSource") && policy.feature("bookSourceSubscription")

    fun scheduledUpdateEnabled(policy: LicensePayload): Boolean =
        manualImportEnabled(policy) && policy.feature("autoSourceSubUpdate")
}
