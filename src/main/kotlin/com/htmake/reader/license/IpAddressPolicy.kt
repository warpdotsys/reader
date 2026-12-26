package com.htmake.reader.license

import java.net.InetAddress

internal enum class IpFamily(val maxPrefix: Int) {
    IPV4(32),
    IPV6(128)
}

/**
 * Strict IP literal validation shared by license payload parsing.
 *
 * IPv4 octets reject shorthand and leading-zero forms, and IPv6 delegates the
 * grammar to the JDK only after restricting input to hexadecimal/colon syntax
 * (with an optional valid embedded IPv4 tail). No DNS lookup can occur.
 */
internal object IpAddressPolicy {
    private val IPV4_OCTET = Regex("^(?:0|[1-9][0-9]{0,2})$")
    private val IPV6_TEXT = Regex("^[0-9a-fA-F:]+$")

    fun familyOf(address: String): IpFamily? = when {
        isValidIpv4(address) -> IpFamily.IPV4
        isValidIpv6(address) -> IpFamily.IPV6
        else -> null
    }

    private fun isValidIpv4(address: String): Boolean {
        val parts = address.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            IPV4_OCTET.matches(part) && (part.toIntOrNull() ?: return@all false) <= 255
        }
    }

    private fun isValidIpv6(address: String): Boolean {
        if (!address.contains(':')) return false
        var candidate = address
        if (candidate.contains('.')) {
            val lastColon = candidate.lastIndexOf(':')
            if (lastColon < 0) return false
            val embeddedIpv4 = candidate.substring(lastColon + 1)
            if (!isValidIpv4(embeddedIpv4)) return false
            candidate = candidate.substring(0, lastColon + 1) + "0:0"
        }
        if (!IPV6_TEXT.matches(candidate)) return false
        return runCatching { InetAddress.getByName(candidate) }.isSuccess
    }
}
