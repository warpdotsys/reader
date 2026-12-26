package io.legado.app.utils

import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.URL
import java.util.BitSet
import java.util.Enumeration
import java.util.regex.Pattern

object NetworkUtils {

    private val urlOptionPattern: Pattern = Pattern.compile("\\s*,\\s*(?=\\{)")
    private val urlSchemePattern: Pattern = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    private val notNeedEncoding: BitSet by lazy {
        BitSet(256).apply {
            for (c in 'a'..'z') set(c.code)
            for (c in 'A'..'Z') set(c.code)
            for (c in '0'..'9') set(c.code)
            for (c in "+-_.\$:()!*@&#,[]") set(c.code)
        }
    }

    private val IPV4_PATTERN = Pattern.compile(
        "^(([0-9]|[1-9][0-9]|1[0-9]{2}|2[0-4][0-9]|25[0-5])\\.){3}" +
            "([0-9]|[1-9][0-9]|1[0-9]{2}|2[0-4][0-9]|25[0-5])$"
    )

    fun getUrl(response: retrofit2.Response<*>): String {
        val networkResponse = response.raw().networkResponse
        return networkResponse?.request?.url?.toString()
            ?: response.raw().request.url.toString()
    }

    fun hasUrlEncoded(str: String): Boolean {
        var needEncode = false
        var i = 0
        while (i < str.length) {
            val c = str[i]
            if (notNeedEncoding.get(c.code)) {
                i++
                continue
            }
            if (c == '%' && i + 2 < str.length) {
                val c1 = str[++i]
                val c2 = str[++i]
                if (isDigit16Char(c1) && isDigit16Char(c2)) {
                    i++
                    continue
                }
            }
            needEncode = true
            break
        }
        return !needEncode
    }

    private fun isDigit16Char(c: Char): Boolean {
        return c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'
    }

    fun getAbsoluteURL(baseURL: String?, relativePath: String): String {
        if (baseURL.isNullOrEmpty()) {
            return relativePath
        }
        if (relativePath.isNullOrEmpty()) {
            return baseURL
        }
        if (urlSchemePattern.matcher(relativePath).find()) {
            return relativePath
        }
        var relativeUrl = relativePath
        try {
            val absoluteUrl = URL(baseURL.substringBefore(","))
            val parseUrl = URL(absoluteUrl, relativePath)
            relativeUrl = parseUrl.toString()
            return relativeUrl
        } catch (e: Exception) {
            e.printStackTrace()
            return relativeUrl
        }
    }

    /**
     * 用于分页/下一章等“是否为同一地址”的比较：保留真实请求 URL 的
     * `,{"retry":...}` 选项用于发请求，但去重和回路检测必须只看地址本身。
     */
    fun getAbsoluteURLWithoutOptions(baseURL: String?, relativePath: String): String {
        val absolute = getAbsoluteURL(baseURL, relativePath)
        val matcher = urlOptionPattern.matcher(absolute)
        return if (matcher.find()) absolute.substring(0, matcher.start()) else absolute
    }

    fun getAbsoluteURL(baseURL: URL?, relativePath: String): String {
        if (baseURL == null) {
            return relativePath
        }
        var relativeUrl = relativePath
        try {
            val parseUrl = URL(baseURL, relativePath)
            relativeUrl = parseUrl.toString()
            return relativeUrl
        } catch (e: Exception) {
            e.printStackTrace()
            return relativeUrl
        }
    }

    fun getBaseUrl(url: String?): String? {
        if (url == null || !url.startsWith("http")) {
            return null
        }
        val index = url.indexOf("/", 9)
        return if (index == -1) {
            url
        } else {
            url.substring(0, index)
        }
    }

    fun getSubDomain(url: String?): String {
        val baseUrl = getBaseUrl(url) ?: return ""
        return if (baseUrl.indexOf(".") == baseUrl.lastIndexOf(".")) {
            baseUrl.substring(baseUrl.lastIndexOf("/") + 1)
        } else {
            baseUrl.substring(baseUrl.indexOf(".") + 1)
        }
    }

    fun getLocalIPAddress(): InetAddress? {
        var enumeration: Enumeration<NetworkInterface>? = null
        try {
            enumeration = NetworkInterface.getNetworkInterfaces()
        } catch (e: SocketException) {
            e.printStackTrace()
        }
        if (enumeration != null) {
            while (enumeration.hasMoreElements()) {
                val nif = enumeration.nextElement()
                var addresses: Enumeration<InetAddress>? = nif.inetAddresses
                while (addresses != null && addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (!address.isLoopbackAddress && isIPv4Address(address.hostAddress)) {
                        return address
                    }
                }
            }
        }
        return null
    }

    fun isIPv4Address(input: String): Boolean {
        return IPV4_PATTERN.matcher(input).matches()
    }
}
