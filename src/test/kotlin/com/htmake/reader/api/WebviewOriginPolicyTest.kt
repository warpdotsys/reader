package com.htmake.reader.api

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebviewOriginPolicyTest {

    @Test
    fun `missing or blank origin stays compatible with non-browser clients`() {
        assertTrue(allowed(null, "reader.example:8080"))
        assertTrue(allowed("", "reader.example:8080"))
        assertTrue(allowed(" \t ", "reader.example:8080"))
    }

    @Test
    fun `same origin accepts default and explicit ports and normalized names`() {
        assertTrue(allowed("http://reader.example.com", "reader.example.com", false))
        assertTrue(allowed("http://reader.example.com:80", "reader.example.com:80", false))
        assertTrue(allowed("http://reader.example.com", "reader.example.com:80", false))
        assertTrue(allowed("http://reader.example.com:80", "reader.example.com", false))
        assertTrue(allowed("HTTP://Reader.Example.Com:8080", "READER.EXAMPLE.COM.:8080", false))
        assertTrue(allowed("http://reader.example.com.", "reader.example.com", false))
        assertTrue(allowed("https://reader.example.com", "reader.example.com:443", true))
        assertTrue(allowed("https://reader.example.com:443", "reader.example.com", true))
        assertTrue(allowed("https://reader.example.com:8443", "reader.example.com:8443", true))
    }

    @Test
    fun `same origin normalizes IPv4 and IPv6 literals`() {
        assertTrue(allowed("http://127.0.0.1", "127.0.0.1:80", false))
        assertTrue(
            allowed(
                "http://[0:0:0:0:0:0:0:1]:8080",
                "[::1]:8080",
                false
            )
        )
        assertTrue(
            allowed(
                "http://[2001:0db8:0:0:0:0:0:1]",
                "[2001:db8::1]:80",
                false
            )
        )
        assertFalse(
            allowed(
                "http://[::1]:8080",
                "[::2]:8080",
                false
            )
        )
    }

    @Test
    fun `same origin rejects scheme port host and transport mismatches`() {
        assertFalse(allowed("http://reader.example.com", "reader.example.com", true))
        assertFalse(allowed("https://reader.example.com", "reader.example.com", false))
        assertFalse(allowed("http://reader.example.com:8081", "reader.example.com:8080", false))
        assertFalse(allowed("http://reader.example.com", "reader.example.com:8080", false))
        assertFalse(allowed("http://sub.reader.example.com", "reader.example.com", false))
        assertFalse(allowed("http://localhost", "127.0.0.1", false))
    }

    @Test
    fun `same origin helper rejects blank null malformed and cross origin values`() {
        assertFalse(WebviewOriginPolicy.isSameOrigin(null, "reader.example", false))
        assertFalse(WebviewOriginPolicy.isSameOrigin("", "reader.example", false))
        assertFalse(WebviewOriginPolicy.isSameOrigin("null", "reader.example", false))
        assertFalse(WebviewOriginPolicy.isSameOrigin("not-an-origin", "reader.example", false))
        assertTrue(WebviewOriginPolicy.isSameOrigin("http://reader.example:8080", "reader.example:8080", false))
        assertFalse(WebviewOriginPolicy.isSameOrigin("https://evil.example", "reader.example:8080", false))
    }
    @Test
    fun `exact configured origin allows only an identical cross origin`() {
        val configured = listOf("https://external.example:8443")

        assertTrue(
            allowed(
                "https://external.example:8443",
                "reader.example:8080",
                false,
                configured
            )
        )
        assertFalse(
            allowed(
                "https://external.example",
                "reader.example:8080",
                false,
                configured
            )
        )
        assertFalse(
            allowed(
                "http://external.example:8443",
                "reader.example:8080",
                false,
                configured
            )
        )
        assertFalse(
            allowed(
                "https://sub.external.example:8443",
                "reader.example:8080",
                false,
                configured
            )
        )
    }

    @Test
    fun `wildcard configured origin matches its base and subdomains only on the same scheme and port`() {
        val configured = listOf("https://*.example.com:8443")

        assertTrue(allowed("https://example.com:8443", "reader.local", true, configured))
        assertTrue(allowed("https://a.example.com:8443", "reader.local", true, configured))
        assertTrue(allowed("https://deep.a.example.com:8443", "reader.local", true, configured))
        assertFalse(allowed("https://evil-example.com:8443", "reader.local", true, configured))
        assertFalse(allowed("https://example.com.evil:8443", "reader.local", true, configured))
        assertFalse(allowed("https://a.example.com:9443", "reader.local", true, configured))
        assertFalse(allowed("http://a.example.com:8443", "reader.local", false, configured))
        assertFalse(allowed("https://a.example.com", "reader.local", true, configured))
    }

    @Test
    fun `wildcard configured origin uses the scheme default port`() {
        val configured = listOf("http://*.example.com")

        assertTrue(allowed("http://example.com:80", "reader.local", false, configured))
        assertTrue(allowed("http://a.example.com", "reader.local", false, configured))
        assertFalse(allowed("http://a.example.com:81", "reader.local", false, configured))
    }

    @Test
    fun `empty allowlist keeps same-origin access and rejects every cross origin`() {
        assertTrue(allowed("http://reader.example:8080", "reader.example:8080", false, emptyList()))
        assertFalse(allowed("http://evil.example", "reader.example:8080", false, emptyList()))
        assertFalse(allowed("http://reader.example:8081", "reader.example:8080", false, emptyList()))
    }

    @Test
    fun `explicit star is the only full opt out`() {
        val configured = listOf("*")

        assertTrue(allowed("https://evil.example", "reader.example:8080", false, configured))
        assertTrue(allowed("null", "reader.example:8080", false, configured))
        assertTrue(allowed("not-an-origin", "reader.example:8080", false, configured))
    }

    @Test
    fun `null malformed path userinfo and non-http origins are rejected`() {
        val invalidOrigins = listOf(
            "null",
            "file:///tmp/page.html",
            "chrome-extension://abcdef",
            "javascript:alert(1)",
            "https://",
            "https://example.com/path",
            "https://example.com?query=1",
            "https://example.com#fragment",
            "https://user@example.com",
            "https://example.com:",
            "https://example.com:0",
            "https://example.com:65536",
            "https://example.com:abc",
            "https://exa mple.com",
            "https://example.com\\evil",
            "https://example.com:443:1",
            "https://[::1",
            "https://[]"
        )

        invalidOrigins.forEach { origin ->
            assertFalse(
                allowed(origin, "example.com", true),
                "expected malformed origin to be rejected: $origin"
            )
        }
    }

    @Test
    fun `malformed allowlist entries cannot widen access`() {
        val configured = listOf(
            "",
            "   ",
            "https://*.example.com:8443/path",
            "https://user@a.example.com",
            "https://*.example.com:99999",
            "https://*.127.0.0.1"
        )

        assertFalse(allowed("https://a.example.com:8443", "reader.local", true, configured))
        assertFalse(allowed("https://127.0.0.1", "reader.local", true, configured))
    }

    @Test
    fun `forwarded transport headers follow the HTTP route rules`() {
        assertTrue(WebviewOriginPolicy.transportIsSecure(true) { null })
        assertFalse(WebviewOriginPolicy.transportIsSecure(false) { null })
        assertTrue(secureWith("X-Forwarded-Proto" to "https"))
        assertTrue(secureWith("X-Forwarded-Proto" to "https, http"))
        assertFalse(secureWith("X-Forwarded-Proto" to "http, https"))
        assertTrue(secureWith("X-Forwarded-Protocol" to "HTTPS"))
        assertTrue(secureWith("X-Url-Scheme" to "Https"))
        assertTrue(secureWith("Via" to "1.1 proxy (HTTPS)"))
        assertFalse(secureWith("Via" to "1.1 proxy"))
        assertFalse(
            WebviewOriginPolicy.transportIsSecure(false) { name ->
                when (name) {
                    "X-Forwarded-Proto" -> "http"
                    "X-Forwarded-Protocol" -> "https"
                    else -> null
                }
            }
        )
    }

    @Test
    fun `forwarded HTTPS enables HTTPS origin matching on a plain handshake`() {
        assertFalse(
            allowed(
                "https://reader.example.com",
                "reader.example.com",
                false,
                emptyList()
            )
        )

        val secure = WebviewOriginPolicy.transportIsSecure(false) { name ->
            if (name == "X-Forwarded-Proto") "https" else null
        }
        assertTrue(secure)
        assertTrue(
            allowed(
                "https://reader.example.com",
                "reader.example.com",
                secure,
                emptyList()
            )
        )
    }

    private fun allowed(
        origin: String?,
        host: String?,
        secureTransport: Boolean = false,
        configured: List<String> = emptyList()
    ): Boolean = WebviewOriginPolicy.isAllowed(
        origin = origin,
        hostHeader = host,
        secureTransport = secureTransport,
        allowedOrigins = configured
    )

    private fun secureWith(header: Pair<String, String>): Boolean =
        WebviewOriginPolicy.transportIsSecure(false) { name ->
            header.second.takeIf { name == header.first }
        }
}
