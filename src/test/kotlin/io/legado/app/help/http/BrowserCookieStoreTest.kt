package io.legado.app.help.http

import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

class BrowserCookieStoreTest {

    @TempDir
    lateinit var tempDir: Path

    private var originalAdapter: ReaderAdapterInterface? = null

    @BeforeEach
    fun installAdapter() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
    }

    @AfterEach
    fun restoreAdapter() {
        val previous = originalAdapter
        if (previous != null) ReaderAdapterHelper.setAdapter(previous)
    }

    @Test
    fun `domain path secure and same-site attributes are applied to stored cookies`() {
        val store = StructuredCookieStore("cookie-semantics-${UUID.randomUUID()}")
        assertTrue(
            store.saveSetCookie(
                "jar",
                "https://sub.example.test/app/page",
                "sid=abc=1; Domain=example.test; Path=/app; Secure; HttpOnly; SameSite=Lax"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                "https://sub.example.test/app/page",
                "strict=1; Domain=example.test; Path=/; Secure; SameSite=Strict"
            )
        )
        assertFalse(
            store.saveSetCookie(
                "jar",
                "https://sub.example.test/app/page",
                "bad=1; Path=/; SameSite=None"
            )
        )

        val sameSite = store.getCookiesForUrl(
            "jar",
            "https://api.example.test/app/item",
            CookieRequestContext("https://www.example.test/home", true, "GET")
        ).map { it.name }.toSet()
        assertEquals(setOf("sid", "strict"), sameSite)

        val pathBoundary = store.getCookiesForUrl(
            "jar",
            "https://api.example.test/application",
            CookieRequestContext("https://www.example.test/home", true, "GET")
        ).map { it.name }.toSet()
        /* /app 不得匹配 /application；仅 Domain=example.test、Path=/ 的 strict 命中。 */
        assertEquals(setOf("strict"), pathBoundary)

        val wrongDomain = store.getCookiesForUrl(
            "jar",
            "https://api.other.test/app/item",
            CookieRequestContext("https://www.other.test/home", true, "GET")
        )
        assertTrue(wrongDomain.isEmpty())

        val insecure = store.getCookiesForUrl(
            "jar",
            "http://api.example.test/app/item",
            CookieRequestContext("http://www.example.test/home", true, "GET")
        )
        assertTrue(insecure.isEmpty())
    }

    @Test
    fun `same-site restrictions distinguish cross-site POST from top-level safe navigation`() {
        val store = StructuredCookieStore("same-site-${UUID.randomUUID()}")
        assertTrue(store.saveSetCookie("jar", "https://a.example.test/", "lax=1; Domain=example.test; Path=/; SameSite=Lax"))
        assertTrue(store.saveSetCookie("jar", "https://a.example.test/", "strict=1; Domain=example.test; Path=/; SameSite=Strict"))

        val crossPost = store.getCookiesForUrl(
            "jar",
            "https://b.example.test/resource",
            CookieRequestContext("https://top.other.test/", true, "POST")
        )
        assertTrue(crossPost.isEmpty())

        val crossGet = store.getCookiesForUrl(
            "jar",
            "https://b.example.test/resource",
            CookieRequestContext("https://top.other.test/", true, "GET")
        ).map { it.name }
        assertEquals(listOf("lax"), crossGet)
    }

    @Test
    fun `max age zero deletes the same cookie identity without touching adjacent paths`() {
        val store = StructuredCookieStore("cookie-expiry-${UUID.randomUUID()}")
        assertTrue(store.saveSetCookie("jar", "https://example.test/app/one", "sid=old; Path=/app"))
        assertTrue(store.saveSetCookie("jar", "https://example.test/other", "sid=keep; Path=/"))
        assertTrue(store.saveSetCookie("jar", "https://example.test/app/two", "sid=; Path=/app; Max-Age=0"))

        val app = store.getCookiesForUrl("jar", "https://example.test/app/three").associate { it.name to it.value }
        val other = store.getCookiesForUrl("jar", "https://example.test/other").associate { it.name to it.value }
        assertEquals("keep", app["sid"])
        assertEquals("keep", other["sid"])
    }

    @Test
    fun `cookie prefixes enforce secure host http and explicit root path rules`() {
        val store = StructuredCookieStore("cookie-prefix-${UUID.randomUUID()}")
        val https = "https://example.test/"
        val http = "http://example.test/"

        assertTrue(store.saveSetCookie("jar", https, "__Secure-good=1; Path=/; Secure"))
        assertFalse(store.saveSetCookie("jar", https, "__Secure-missing=1; Path=/"))
        assertFalse(store.saveSetCookie("jar", http, "__Secure-http=1; Path=/; Secure"))

        assertTrue(store.saveSetCookie("jar", https, "__Host-good=1; Path=/; Secure"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-domain=1; Path=/; Secure; Domain=example.test"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-path=1; Path=/app; Secure"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-default=1; Secure"))
        assertFalse(store.saveSetCookie("jar", http, "__Host-http=1; Path=/; Secure"))

        assertTrue(store.saveSetCookie("jar", https, "__Http-good=1; Path=/; Secure; HttpOnly"))
        assertFalse(store.saveSetCookie("jar", https, "__Http-nohttp=1; Path=/; Secure"))
        assertFalse(store.saveSetCookie("jar", https, "__Http-nosecure=1; Path=/; HttpOnly"))

        assertTrue(store.saveSetCookie("jar", https, "__Host-Http-good=1; Path=/; Secure; HttpOnly"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-Http-nohttp=1; Path=/; Secure"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-Http-domain=1; Path=/; Secure; HttpOnly; Domain=example.test"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-Http-path=1; Path=/app; Secure; HttpOnly"))

        /* Chrome 对前缀大写/小写一视同仁；未命中前缀的普通 Cookie 不受约束。 */
        assertFalse(store.saveSetCookie("jar", https, "__secure-lower-missing=1; Path=/"))
        assertFalse(store.saveSetCookie("jar", https, "__host-lower-badpath=1; Path=/app; Secure"))
        assertTrue(store.saveSetCookie("jar", https, "__secure-lower-good=1; Path=/; Secure"))
        assertTrue(store.saveSetCookie("jar", https, "regular-cookie=1; Path=/"))

        assertTrue(store.saveSetCookie("jar", https, "__Host-keep=1; Path=/; Secure"))
        assertFalse(store.saveSetCookie("jar", https, "__Host-keep=; Path=/; Secure; Domain=example.test; Max-Age=0"))

        val names = store.getStoredCookies("jar").map { it.name }.toSet()
        assertEquals(
            setOf(
                "__Secure-good",
                "__Host-good",
                "__Http-good",
                "__Host-Http-good",
                "__secure-lower-good",
                "regular-cookie",
                "__Host-keep"
            ),
            names
        )
        assertEquals("1", store.getStoredCookies("jar").first { it.name == "__Host-keep" }.value)
    }

    @Test
    fun `domain attribute matching a public suffix falls back to host only`() {
        val store = StructuredCookieStore("cookie-psl-${UUID.randomUUID()}")
        assertTrue(
            store.saveSetCookie(
                "jar",
                "https://httpbin.org/",
                "pub=1; Path=/; Domain=httpbin.org"
            )
        )
        val stored = store.getStoredCookies("jar").first { it.name == "pub" }
        assertTrue(stored.hostOnly)
        assertEquals("httpbin.org", stored.domain)

        val sameHost = store.getCookiesForUrl("jar", "https://httpbin.org/cookies")
            .map { it.name }
        val subdomain = store.getCookiesForUrl("jar", "https://www.httpbin.org/cookies")
            .map { it.name }
        assertTrue("pub" in sameHost)
        assertTrue("pub" !in subdomain)
    }

    @Test
    fun `cookie pair size limit and persistent lifetime cap match browser limits`() {
        val store = StructuredCookieStore("cookie-limits-${UUID.randomUUID()}")
        val url = "https://example.test/"
        val now = System.currentTimeMillis()

        fun pair(totalBytes: Int, name: String = "c"): String =
            "$name=${"x".repeat(totalBytes - name.length)}; Path=/"

        assertTrue(store.saveSetCookie("jar", url, pair(4096)))
        assertEquals(4096, store.getStoredCookies("jar").first().let {
            it.name.toByteArray(Charsets.UTF_8).size +
                it.value.toByteArray(Charsets.UTF_8).size
        })

        assertFalse(store.saveSetCookie("jar", url, pair(4097)))
        val preserved = store.getStoredCookies("jar").first()
        assertEquals(4095, preserved.value.length)

        assertTrue(
            store.saveSetCookie(
                "jar",
                url,
                "maxage=1; Path=/; Max-Age=100000000"
            )
        )
        val maxAge = store.getStoredCookies("jar").first { it.name == "maxage" }
        assertTrue(maxAge.persistent)
        assertTrue(maxAge.expiresAt in (now + 400L * 24 * 60 * 60 * 1000 - 2000)..(now + 400L * 24 * 60 * 60 * 1000 + 2000))

        assertTrue(
            store.saveSetCookie(
                "jar",
                url,
                "expires=1; Path=/; Expires=Wed, 01 Jan 2099 00:00:00 GMT"
            )
        )
        val expires = store.getStoredCookies("jar").first { it.name == "expires" }
        assertTrue(expires.persistent)
        assertTrue(expires.expiresAt in (now + 400L * 24 * 60 * 60 * 1000 - 2000)..(now + 400L * 24 * 60 * 60 * 1000 + 2000))
    }

    @Test
    fun `secure cookies use trustworthy loopback origins and reject ordinary http`() {
        val store = StructuredCookieStore("cookie-secure-origin-${UUID.randomUUID()}")

        assertTrue(
            store.saveSetCookie(
                "jar",
                "http://localhost:8080/",
                "__Secure-local=1; Path=/; Secure"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                "http://sub.localhost:8080/",
                "__Host-sub=1; Path=/; Secure"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                "http://127.0.0.1:8080/",
                "__Secure-loopback=1; Path=/; Secure"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                "http://[::1]:8080/",
                "ipv6Loopback=1; Path=/; Secure"
            )
        )
        assertFalse(
            store.saveSetCookie(
                "jar",
                "http://lvh.me:8080/",
                "ordinarySecure=1; Path=/; Secure"
            )
        )
        assertFalse(
            store.saveSetCookie(
                "jar",
                "http://lvh.me:8080/",
                "__Secure-insecure=1; Path=/; Secure"
            )
        )

        assertTrue(
            store.getCookiesForUrl("jar", "http://localhost:8080/app").any {
                it.name == "__Secure-local"
            }
        )
        assertTrue(
            store.getCookiesForUrl("jar", "http://sub.localhost:8080/app").any {
                it.name == "__Host-sub"
            }
        )
        assertTrue(
            store.getCookiesForUrl("jar", "http://127.0.0.1:8080/app").any {
                it.name == "__Secure-loopback"
            }
        )
        assertTrue(
            store.getCookiesForUrl("jar", "http://[::1]:8080/app").any {
                it.name == "ipv6Loopback"
            }
        )
        assertTrue(
            store.getStoredCookies("jar").none {
                it.name == "ordinarySecure" || it.name == "__Secure-insecure"
            }
        )
    }

    @Test
    fun `partitioned cookies require secure and isolate by top-level site`() {
        val store = StructuredCookieStore("cookie-partitioned-${UUID.randomUUID()}")
        val requestUrl = "https://third.example.test/app"

        assertFalse(
            store.saveSetCookie(
                "jar",
                requestUrl,
                "part=bad; Path=/; SameSite=None; Partitioned"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                requestUrl,
                "part=alpha; Path=/; Secure; SameSite=None; Partitioned",
                CookieRequestContext("https://top.alpha.test/page")
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                requestUrl,
                "part=beta; Path=/; Secure; SameSite=None; Partitioned",
                CookieRequestContext("https://top.beta.test/page")
            )
        )

        val stored = store.getStoredCookies("jar")
        assertEquals(2, stored.size)
        assertEquals(
            setOf("https://alpha.test", "https://beta.test"),
            stored.mapNotNull { it.partitionKey }.toSet()
        )
        assertTrue(stored.all { it.partitioned && it.secure })

        assertEquals(
            "alpha",
            store.getCookiesForUrl(
                "jar",
                requestUrl,
                CookieRequestContext("https://www.alpha.test/page")
            ).single().value
        )
        assertEquals(
            "beta",
            store.getCookiesForUrl(
                "jar",
                requestUrl,
                CookieRequestContext("https://sub.beta.test/page")
            ).single().value
        )
        assertTrue(
            store.getCookiesForUrl(
                "jar",
                requestUrl,
                CookieRequestContext("https://other.test/page")
            ).isEmpty()
        )
        assertTrue(store.getCookiesForUrl("jar", requestUrl).isEmpty())
    }

    @Test
    fun `cookie header keeps creation update order within equal path length`() {
        val store = StructuredCookieStore("cookie-order-${UUID.randomUUID()}")
        val url = "https://example.test/"

        assertTrue(store.saveSetCookie("jar", url, "z=1; Path=/"))
        assertTrue(store.saveSetCookie("jar", url, "a=2; Path=/"))
        assertTrue(store.saveSetCookie("jar", url, "c=3; Path=/"))
        assertEquals("z=1; a=2; c=3", store.getCookieHeader("jar", url))

        assertTrue(store.saveSetCookie("jar", url, "a=updated; Path=/"))
        assertEquals("z=1; c=3; a=updated", store.getCookieHeader("jar", url))

        val pathStore = StructuredCookieStore("cookie-path-order-${UUID.randomUUID()}")
        assertTrue(pathStore.saveSetCookie("jar", url, "root1=1; Path=/"))
        assertTrue(pathStore.saveSetCookie("jar", url, "app1=1; Path=/app"))
        assertTrue(pathStore.saveSetCookie("jar", url, "root2=2; Path=/"))
        assertTrue(pathStore.saveSetCookie("jar", url, "app2=2; Path=/app"))
        assertEquals(
            "app1=1; app2=2; root1=1; root2=2",
            pathStore.getCookieHeader("jar", "https://example.test/app/echo")
        )
    }

    @Test
    fun `quoted SameSite values are ignored like unknown values`() {
        val store = StructuredCookieStore("cookie-quoted-samesite-${UUID.randomUUID()}")
        val url = "https://example.test/"

        assertTrue(
            store.saveSetCookie(
                "jar",
                url,
                "quotedStrict=1; Path=/; SameSite=\"Strict\""
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                url,
                "quotedNone=1; Path=/; Secure; SameSite=\"None\""
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                url,
                "quotedNoneNoSecure=1; Path=/; SameSite=\"None\""
            )
        )
        val stored = store.getStoredCookies("jar").associateBy { it.name }
        assertEquals(CookieSameSite.UNSPECIFIED, stored.getValue("quotedStrict").sameSite)
        assertEquals(CookieSameSite.UNSPECIFIED, stored.getValue("quotedNone").sameSite)
        assertEquals(CookieSameSite.UNSPECIFIED, stored.getValue("quotedNoneNoSecure").sameSite)
    }

    @Test
    fun `redirect method transitions drive SameSite Lax cookie loading`() {
        val store = CookieStore("cookie-redirect-method-${UUID.randomUUID()}")
        assertTrue(
            store.saveSetCookie(
                "jar",
                "http://127.0.0.1/set",
                "lax=1; Path=/; SameSite=Lax"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                "http://127.0.0.1/set",
                "strict=1; Path=/; SameSite=Strict"
            )
        )
        val start = "http://localhost/start".toHttpUrl()
        val target = "http://127.0.0.1/echo".toHttpUrl()

        fun newJar(method: String) = BrowserCookieJar(
            cookieStore = store,
            jarBucket = "jar",
            manualBucket = null,
            includeStoredJar = true,
            fixedCookies = emptyList(),
            initialUrl = start.toString(),
            initialMethod = method,
            topLevelNavigation = true
        )

        val postBefore302 = newJar("POST")
        assertTrue(postBefore302.loadForRequest(target).isEmpty())
        postBefore302.recordResponse(
            start,
            "POST",
            302,
            target.toString(),
            emptyList()
        )
        assertEquals(
            listOf("lax"),
            postBefore302.loadForRequest(target).map { it.name }
        )

        val postAfter303 = newJar("POST")
        postAfter303.recordResponse(
            start,
            "POST",
            303,
            target.toString(),
            emptyList()
        )
        assertEquals(
            listOf("lax"),
            postAfter303.loadForRequest(target).map { it.name }
        )

        val postAfter307 = newJar("POST")
        postAfter307.recordResponse(
            start,
            "POST",
            307,
            target.toString(),
            emptyList()
        )
        assertTrue(postAfter307.loadForRequest(target).isEmpty())

        val retryAfterFailure = newJar("POST")
        retryAfterFailure.recordResponse(
            start,
            "POST",
            401,
            null,
            emptyList()
        )
        assertTrue(retryAfterFailure.loadForRequest(target).isEmpty())
    }

    @Test
    fun `registrable domain cookie quota purges oldest batch to 150`() {
        val store = StructuredCookieStore("cookie-quota-${UUID.randomUUID()}")
        val root = "https://lvh.me/set"
        val www = "https://www.lvh.me/set"

        for (index in 0 until 100) {
            assertTrue(store.saveSetCookie("jar", root, "a$index=1; Path=/"))
        }
        for (index in 0 until 80) {
            assertTrue(store.saveSetCookie("jar", www, "b$index=1; Path=/"))
        }
        assertEquals(180, store.getStoredCookies("jar").size)

        assertTrue(store.saveSetCookie("jar", www, "b80=1; Path=/"))
        val stored = store.getStoredCookies("jar")
        assertEquals(150, stored.size)
        val names = stored.map { it.name }.toSet()
        for (index in 0..30) {
            assertFalse("a$index" in names, "oldest a$index should be purged")
        }
        for (index in 31 until 100) {
            assertTrue("a$index" in names, "recent a$index should be retained")
        }
        for (index in 0..80) {
            assertTrue("b$index" in names, "www b$index should share quota and remain")
        }
    }

    @Test
    fun `last malformed cookie attributes and empty domain follow Chrome tolerance`() {
        val store = StructuredCookieStore("cookie-attrs-${UUID.randomUUID()}")
        val https = "https://sub.example.test/deep/set"
        val now = System.currentTimeMillis()

        assertTrue(store.saveSetCookie("jar", https, "badMax=1; Path=/; Max-Age=abc"))
        assertTrue(store.saveSetCookie("jar", https, "decimalMax=1; Path=/; Max-Age=1.5"))
        assertFalse(store.getStoredCookies("jar").first { it.name == "badMax" }.persistent)
        assertFalse(store.getStoredCookies("jar").first { it.name == "decimalMax" }.persistent)

        assertTrue(store.saveSetCookie("jar", https, "plusMax=1; Path=/; Max-Age=+10"))
        val plus = store.getStoredCookies("jar").first { it.name == "plusMax" }
        assertTrue(plus.persistent)
        assertTrue(plus.expiresAt in (now + 9000)..(now + 11000))

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "hugeMax=1; Path=/; Max-Age=999999999999999999"
            )
        )
        val huge = store.getStoredCookies("jar").first { it.name == "hugeMax" }
        assertTrue(huge.persistent)
        assertTrue(huge.expiresAt <= now + 400L * 24 * 60 * 60 * 1000 + 2000)

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "dupMax=1; Path=/; Max-Age=10; Max-Age=abc"
            )
        )
        assertFalse(store.getStoredCookies("jar").first { it.name == "dupMax" }.persistent)

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "dupMaxGood=1; Path=/; Max-Age=abc; Max-Age=10"
            )
        )
        val dupGood = store.getStoredCookies("jar").first { it.name == "dupMaxGood" }
        assertTrue(dupGood.persistent)
        assertTrue(dupGood.expiresAt in (now + 9000)..(now + 12000))

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "dupExpires=1; Path=/; Expires=Wed, 01 Jan 2099 00:00:00 GMT; Expires=bad"
            )
        )
        assertFalse(store.getStoredCookies("jar").first { it.name == "dupExpires" }.persistent)

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "expiresWithBadMax=1; Path=/; Expires=Wed, 01 Jan 2099 00:00:00 GMT; Max-Age=abc"
            )
        )
        assertTrue(store.getStoredCookies("jar").first { it.name == "expiresWithBadMax" }.persistent)

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "emptyDomain=1; Path=/; Domain=example.test; Domain="
            )
        )
        val hostOnly = store.getStoredCookies("jar").first { it.name == "emptyDomain" }
        assertTrue(hostOnly.hostOnly)
        assertEquals("sub.example.test", hostOnly.domain)

        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "__Host-empty-domain=1; Path=/; Secure; Domain="
            )
        )
        assertFalse(
            store.saveSetCookie(
                "jar",
                https,
                "badLastDomain=1; Path=/; Domain=example.test; Domain=."
            )
        )
        assertFalse(
            store.saveSetCookie(
                "jar",
                https,
                "__Host-quoted-path=1; Path=\"/\"; Secure"
            )
        )
        assertTrue(
            store.saveSetCookie(
                "jar",
                https,
                "domainBadThenGood=1; Path=/; Domain=other.test; Domain=example.test"
            )
        )
        assertFalse(
            store.saveSetCookie(
                "jar",
                https,
                "domainGoodThenForeign=1; Path=/; Domain=example.test; Domain=other.test"
            )
        )
    }

    private class TempAdapter(private val root: Path) : ReaderAdapterInterface {
        override fun getWorkDir(vararg subDirFiles: String): String {
            var path = root
            subDirFiles.filter { it.isNotEmpty() }.forEach { path = path.resolve(it) }
            return path.toString()
        }

        override fun getWorkDir(subPath: String): String =
            if (subPath.isEmpty()) root.toString() else root.resolve(subPath).toString()

        override fun getCacheDir(): String = root.resolve("cache").toString()

        override suspend fun getStrResponseByRemoteWebview(
            url: String?,
            html: String?,
            encode: String?,
            tag: String?,
            headerMap: Map<String, String>?,
            sourceRegex: String?,
            javaScript: String?,
            proxy: String?,
            post: Boolean,
            body: String?,
            userNameSpace: String,
            debugLog: DebugLog?
        ): StrResponse? = null
    }
}
