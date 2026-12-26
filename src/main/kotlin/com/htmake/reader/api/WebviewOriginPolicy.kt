package com.htmake.reader.api

import com.htmake.reader.license.LicenseService
import java.net.InetAddress
import java.util.Locale

/**
 * `/api/webview/live` 的 Origin 校验。
 *
 * 浏览器在同源页面发起的 WebSocket 握手会携带页面 Origin；缺少 Origin 的客户端
 * 不是浏览器跨源场景，保持可用。浏览器 Origin 必须与 WebSocket 握手 Host 同源，
 * 或者显式命中许可证 allowedOrigins。空 allowedOrigins 表示未配置额外来源，
 * 不能像普通 HTTP 接口那样解释为“放行全部”。只有显式 `*` 才完全关闭 Origin 限制。
 */
internal object WebviewOriginPolicy {

    private data class Authority(
        val hostKey: String,
        val domain: String?,
        val port: Int,
    )

    private data class Origin(
        val scheme: String,
        val hostKey: String,
        val domain: String?,
        val port: Int,
    )

    fun isAllowed(
        origin: String?,
        hostHeader: String?,
        secureTransport: Boolean,
        allowedOrigins: List<String>
    ): Boolean {
        if (origin.isNullOrBlank()) return true
        val candidates = allowedOrigins.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        if ("*" in candidates) return true

        val rawOrigin = origin.trim()
        if (rawOrigin.equals("null", ignoreCase = true)) return false
        val parsedOrigin = parseOrigin(rawOrigin) ?: return false

        if (isSameOrigin(rawOrigin, hostHeader, secureTransport)) {
            return true
        }

        return candidates.any { matchesConfiguredOrigin(parsedOrigin, it) }
    }

    fun isSameOrigin(origin: String?, hostHeader: String?, secureTransport: Boolean): Boolean {
        if (origin.isNullOrBlank()) return false
        val rawOrigin = origin.trim()
        if (rawOrigin.equals("null", ignoreCase = true)) return false
        val parsedOrigin = parseOrigin(rawOrigin) ?: return false
        val expectedScheme = if (secureTransport) "https" else "http"
        val requestAuthority = hostHeader
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { parseAuthority(it, expectedScheme) }
            ?: return false
        return parsedOrigin.scheme == expectedScheme &&
            parsedOrigin.hostKey == requestAuthority.hostKey &&
            parsedOrigin.port == requestAuthority.port
    }

    /**
     * 可信反向代理白名单（IP/CIDR）。为空表示未显式配置，兼容历史部署语义信任转发协议头；
     * 非空时仅当直连 socket peer 命中该列表，才采信 X-Forwarded-Proto / Via 等协议头。
     */
    @Volatile
    private var trustedProxies: List<String> = emptyList()

    fun setTrustedProxies(raw: String?) {
        trustedProxies = raw
            ?.split(',', ';', ' ', '\t', '\n', '\r')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    }

    /**
     * 与 HTTP 接口的 HTTPS 判断保持一致，支持 TLS 终止代理传递的协议头。
     */
    fun transportIsSecure(isSsl: Boolean, header: (String) -> String?): Boolean =
        transportIsSecure(isSsl, remoteIp = null, trustedProxyPatterns = emptyList(), header = header)

    fun transportIsSecure(
        isSsl: Boolean,
        remoteIp: String?,
        trustedProxyPatterns: List<String> = trustedProxies,
        header: (String) -> String?
    ): Boolean {
        if (isSsl) return true
        if (trustedProxyPatterns.isNotEmpty() &&
            !LicenseService.matchesIpAllowlist(trustedProxyPatterns, remoteIp)
        ) {
            return false
        }
        val forwarded = header("X-Forwarded-Proto")
            ?: header("X-Forwarded-Protocol")
            ?: header("X-Url-Scheme")
        if (!forwarded.isNullOrBlank() && forwarded.substringBefore(',').trim().equals("https", true)) {
            return true
        }
        return header("Via")?.contains("https", ignoreCase = true) == true
    }

    private fun matchesConfiguredOrigin(origin: Origin, configured: String): Boolean {
        val separator = configured.indexOf("://")
        if (separator <= 0) return false
        val scheme = configured.substring(0, separator).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return false
        val rawPattern = configured.substring(separator + 3)
        if (rawPattern.isEmpty()) return false

        if (rawPattern.startsWith("*.")) {
            val base = rawPattern.removePrefix("*.")
            val parsed = parseAuthority(base, scheme) ?: return false
            if (scheme != origin.scheme || parsed.port != origin.port) return false
            val baseDomain = parsed.domain ?: return false
            val candidate = origin.domain ?: return false
            return candidate == baseDomain || candidate.endsWith(".$baseDomain")
        }

        val parsed = parseAuthority(rawPattern, scheme) ?: return false
        return scheme == origin.scheme &&
            parsed.hostKey == origin.hostKey &&
            parsed.port == origin.port
    }

    private fun parseOrigin(value: String): Origin? {
        val separator = value.indexOf("://")
        if (separator <= 0 || value.indexOf("://", separator + 3) >= 0) return null
        val scheme = value.substring(0, separator).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        val rawAuthority = value.substring(separator + 3)
        if (rawAuthority.isEmpty() || rawAuthority.any { it <= ' ' || it in "/?#@\\" }) {
            return null
        }
        val authority = parseAuthority(rawAuthority, scheme) ?: return null
        return Origin(scheme, authority.hostKey, authority.domain, authority.port)
    }

    private fun parseAuthority(raw: String, scheme: String): Authority? {
        if (raw.isEmpty() || raw.any { it <= ' ' || it in "/?#@\\" }) return null
        val host = raw

        var hostText: String
        var portText: String? = null
        var bracketedIpv6 = false
        when {
            host.startsWith("[") -> {
                val closing = host.indexOf(']')
                if (closing <= 1) return null
                bracketedIpv6 = true
                hostText = host.substring(1, closing)
                val suffix = host.substring(closing + 1)
                if (suffix.isNotEmpty()) {
                    if (!suffix.startsWith(":")) return null
                    portText = suffix.substring(1)
                    if (portText.isEmpty()) return null
                }
            }
            host.count { it == ':' } == 1 -> {
                val colon = host.lastIndexOf(':')
                hostText = host.substring(0, colon)
                portText = host.substring(colon + 1)
                if (hostText.isEmpty() || portText.isEmpty()) return null
            }
            host.count { it == ':' } > 1 -> {
                // Vert.x 的 host() 在部分部署中可能返回未加方括号的 IPv6 地址。
                hostText = host
            }
            else -> hostText = host
        }

        val port = if (portText == null) {
            if (scheme == "https") 443 else 80
        } else {
            portText.takeIf { text -> text.all { it.isDigit() } }
                ?.toIntOrNull()
                ?.takeIf { it in 1..65535 }
                ?: return null
        }

        val normalizedHost = normalizeHost(hostText, bracketedIpv6) ?: return null
        return Authority(normalizedHost.first, normalizedHost.second, port)
    }

    /** @return normalized host key and DNS name (null for IP literals). */
    private fun normalizeHost(rawHost: String, bracketedIpv6: Boolean): Pair<String, String?>? {
        if (rawHost.isEmpty()) return null
        val ipv6 = bracketedIpv6 || rawHost.count { it == ':' } > 1
        if (ipv6) {
            if (!rawHost.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                return null
            }
            return try {
                val canonical = InetAddress.getByName(rawHost).hostAddress.lowercase(Locale.ROOT)
                "ipv6:$canonical" to null
            } catch (_: Exception) {
                null
            }
        }

        val host = rawHost.lowercase(Locale.ROOT).removeSuffix(".")
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { !(it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-') }) return null
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.first() == '-' || it.last() == '-' }) {
            return null
        }

        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part ->
                part.length <= 3 && (part == "0" || !part.startsWith('0')) && part.all { it.isDigit() }
            }
        ) {
            val octets = ipv4Parts.map { it.toIntOrNull() ?: return null }
            if (octets.all { it in 0..255 }) {
                return "ipv4:${octets.joinToString(".") { it.toString() }}" to null
            }
        }
        return "dns:$host" to host
    }
}
