package com.htmake.reader.license

internal object LocalBookPolicy {
    fun featureEnabled(policy: LicensePayload): Boolean = policy.feature("localBook")
}
