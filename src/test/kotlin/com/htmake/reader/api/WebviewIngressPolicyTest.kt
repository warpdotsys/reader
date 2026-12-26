package com.htmake.reader.api

import com.htmake.reader.license.LicensePayload
import io.vertx.core.net.SocketAddress
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebviewIngressPolicyTest {

    @Test
    fun `webview handshake applies allowedIps to the direct socket peer`() {
        val policy = LicensePayload(
            allowedIps = listOf("10.0.0.0/8", "2001:db8::/32")
        )

        assertTrue(
            WebviewIngressPolicy.ipAllowed(
                policy,
                SocketAddress.inetSocketAddress(50000, "10.20.30.40")
            )
        )
        assertTrue(
            WebviewIngressPolicy.ipAllowed(
                policy,
                SocketAddress.inetSocketAddress(50001, "2001:db8::42")
            )
        )
        assertFalse(
            WebviewIngressPolicy.ipAllowed(
                policy,
                SocketAddress.inetSocketAddress(50002, "203.0.113.7")
            )
        )
        assertFalse(WebviewIngressPolicy.ipAllowed(policy, null))
    }

    @Test
    fun `empty or wildcard allowedIps keeps webview handshake available`() {
        assertTrue(WebviewIngressPolicy.ipAllowed(LicensePayload(), null))
        assertTrue(
            WebviewIngressPolicy.ipAllowed(
                LicensePayload(allowedIps = listOf("*")),
                null
            )
        )
    }

    @Test
    fun `requireHttps rejects plaintext webview websocket and accepts a secure transport`() {
        val plaintextPolicy = LicensePayload(requireHttps = true)
        assertFalse(WebviewIngressPolicy.transportAllowed(plaintextPolicy, secureTransport = false))
        assertTrue(WebviewIngressPolicy.transportAllowed(plaintextPolicy, secureTransport = true))
        assertTrue(
            WebviewIngressPolicy.transportAllowed(
                LicensePayload(requireHttps = false),
                secureTransport = false
            )
        )
    }

    @Test
    fun `trustedProxies restricts forwarded https headers to configured proxy peers`() {
        val spoofedHeader: (String) -> String? = { name ->
            if (name.equals("X-Forwarded-Proto", ignoreCase = true)) "https" else null
        }

        // Empty trustedProxies preserves historical compatibility
        assertTrue(
            WebviewOriginPolicy.transportIsSecure(
                isSsl = false,
                remoteIp = "127.0.0.1",
                trustedProxyPatterns = emptyList(),
                header = spoofedHeader
            )
        )

        // When configured, untrusted peers cannot spoof HTTPS via X-Forwarded-Proto
        val proxies = listOf("10.0.0.0/8", "2001:db8::1")
        assertFalse(
            WebviewOriginPolicy.transportIsSecure(
                isSsl = false,
                remoteIp = "127.0.0.1",
                trustedProxyPatterns = proxies,
                header = spoofedHeader
            )
        )
        assertFalse(
            WebviewOriginPolicy.transportIsSecure(
                isSsl = false,
                remoteIp = null,
                trustedProxyPatterns = proxies,
                header = spoofedHeader
            )
        )
        assertTrue(
            WebviewOriginPolicy.transportIsSecure(
                isSsl = false,
                remoteIp = "10.1.2.3",
                trustedProxyPatterns = proxies,
                header = spoofedHeader
            )
        )
        assertTrue(
            WebviewOriginPolicy.transportIsSecure(
                isSsl = false,
                remoteIp = "2001:db8::1",
                trustedProxyPatterns = proxies,
                header = spoofedHeader
            )
        )
        // Direct TLS is always accepted regardless of trustedProxies
        assertTrue(
            WebviewOriginPolicy.transportIsSecure(
                isSsl = true,
                remoteIp = "203.0.113.9",
                trustedProxyPatterns = proxies,
                header = { null }
            )
        )
    }
}
