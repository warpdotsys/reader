package com.htmake.reader.license

/**
 * Resolves the effective quota for a newly created user.
 *
 * An omitted request value starts from the license's default for new users.
 * An explicit value above the license ceiling is rejected, while a default
 * above the ceiling is clamped to the intersection of both policy limits.
 */
internal sealed interface UserLimitDecision {
    data class Allowed(val limit: Int) : UserLimitDecision
    data class Rejected(val max: Int) : UserLimitDecision
}

internal object DefaultUserPolicy {
    fun resolveLimit(requested: Int?, defaultValue: Int, licenseMax: Int): UserLimitDecision {
        if (requested != null && licenseMax > 0 && requested > licenseMax) {
            return UserLimitDecision.Rejected(licenseMax)
        }
        return UserLimitDecision.Allowed(
            LicenseService.effectiveLimit(requested ?: defaultValue, licenseMax)
        )
    }
}
