package io.legado.app.help

import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.adapters.RemoteWebviewRequest
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import io.legado.app.model.analyzeRule.QueryTTF
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.UUID

class CacheManagerTest {

    @field:TempDir
    lateinit var tempDir: Path

    private var originalAdapter: ReaderAdapterInterface? = null

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
    }

    @AfterEach
    fun tearDown() {
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `expired QueryTTF entry is physically removed from memory cache`() {
        val manager = CacheManager("ttf-expire-${UUID.randomUUID()}")
        val font = loadFont()
        manager.put("font-expired", font, 1)
        assertSame(font, manager.getQueryTTF("font-expired"))

        Thread.sleep(1_100)

        assertNull(manager.getQueryTTF("font-expired"))
        assertTrue(queryTtfMap(manager).isEmpty())
    }

    @Test
    fun `deleting or replacing a QueryTTF entry clears the memory cache`() {
        val manager = CacheManager("ttf-replace-${UUID.randomUUID()}")
        val font = loadFont()

        manager.put("font-replace", font, 0)
        manager.put("font-replace", "ordinary-cache-value", 0)
        assertNull(manager.getQueryTTF("font-replace"))

        manager.put("font-delete", font, 0)
        assertNotNull(manager.getQueryTTF("font-delete"))
        manager.delete("font-delete")
        assertNull(manager.getQueryTTF("font-delete"))
        assertTrue(queryTtfMap(manager).isEmpty())
    }

    @Test
    fun `concurrent QueryTTF put get and delete never corrupt the memory cache`() {
        val manager = CacheManager("ttf-concurrent-${UUID.randomUUID()}")
        val font = loadFont()
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val futures = (0 until 8).map { worker ->
            pool.submit {
                start.await()
                repeat(250) { index ->
                    val key = "font-${index % 4}"
                    if ((worker + index) % 3 == 0) {
                        manager.delete(key)
                    } else {
                        manager.put(key, font, 0)
                    }
                    val cached = manager.getQueryTTF(key)
                    assertTrue(cached == null || cached === font)
                }
            }
        }
        start.countDown()
        futures.forEach { it.get(20, TimeUnit.SECONDS) }
        pool.shutdownNow()
        assertTrue(queryTtfMap(manager).size <= 4)
    }

    @Test
    fun `runtime cache keeps strings numbers bytes files ttl and explicit deletion`() {
        val manager = CacheManager("primitive-${UUID.randomUUID()}")
        val permanentBytes = byteArrayOf(0x00, 0x01, 0x7F, 0x80.toByte(), 0xFF.toByte())
        val expiringBytes = byteArrayOf(0x10, 0x20, 0x30, 0x40)

        manager.put("text", "hello")
        manager.put("int", 42)
        manager.put("long", 9_007_199_254_740_001L)
        manager.put("double", 1.25)
        manager.put("float", 2.5f)
        manager.put("bytes", permanentBytes)
        manager.put("bytes-ttl", expiringBytes, 1)
        manager.put("text-ttl", "short-lived", 1)
        manager.putFile("file", "{\"ok\":true}", 1)

        assertEquals("hello", manager.get("text"))
        assertEquals(42, manager.getInt("int"))
        assertEquals(9_007_199_254_740_001L, manager.getLong("long"))
        assertEquals(1.25, manager.getDouble("double"))
        assertEquals(2.5f, manager.getFloat("float"))
        assertArrayEquals(permanentBytes, manager.getByteArray("bytes"))
        assertEquals("{\"ok\":true}", manager.getFile("file"))
        assertArrayEquals(expiringBytes, manager.getByteArray("bytes-ttl"))

        manager.put("not-a-number", "seven")
        assertNull(manager.getInt("not-a-number"))
        assertNull(manager.getLong("not-a-number"))
        assertNull(manager.getDouble("not-a-number"))
        assertNull(manager.getFloat("not-a-number"))
        manager.put("", "ignored")
        assertNull(manager.get(""))
        assertNull(manager.getInt(""))
        assertNull(manager.getByteArray(""))
        assertNull(manager.getFile(""))

        Thread.sleep(1_100)

        assertNull(manager.get("text-ttl"))
        assertNull(manager.getByteArray("bytes-ttl"))
        assertNull(manager.getFile("file"))
        assertArrayEquals(permanentBytes, manager.getByteArray("bytes"))

        manager.delete("text")
        manager.delete("bytes")
        manager.delete("")
        assertNull(manager.get("text"))
        assertNull(manager.getByteArray("bytes"))
    }

    @Test
    fun `memory cache supports legado-E APIs with namespace isolation and variable cleanup`() {
        val nsA = CacheManager("mem-a-${UUID.randomUUID()}")
        val nsB = CacheManager("mem-b-${UUID.randomUUID()}")

        nsA.putMemory("v_token", "alpha")
        nsA.putMemory("userInfo_1", "userA")
        nsA.putMemory("loginHeader_1", "hdr")
        nsA.putMemory("sourceVariable_1", "sv")
        nsA.putMemory("keep_key", "stay")
        nsB.putMemory("v_token", "beta")

        assertEquals("alpha", nsA.getFromMemory("v_token"))
        assertEquals("beta", nsB.getFromMemory("v_token"))

        nsA.clearSourceVariables()
        assertNull(nsA.getFromMemory("v_token"))
        assertNull(nsA.getFromMemory("userInfo_1"))
        assertNull(nsA.getFromMemory("loginHeader_1"))
        assertNull(nsA.getFromMemory("sourceVariable_1"))
        assertEquals("stay", nsA.getFromMemory("keep_key"))
        assertEquals("beta", nsB.getFromMemory("v_token"))

        nsA.deleteMemory("keep_key")
        assertNull(nsA.getFromMemory("keep_key"))
    }

    @Test
    fun `memory cache enforces entry count and byte bounds`() {
        val manager = CacheManager("mem-bound-${UUID.randomUUID()}")
        // Oversized single entry (>4 MiB) is rejected instead of exhausting heap
        manager.putMemory("huge", ByteArray(5 * 1024 * 1024))
        assertNull(manager.getFromMemory("huge"))

        repeat(600) { idx ->
            manager.putMemory("k-$idx", "val-$idx")
        }
        assertNull(manager.getFromMemory("k-0"))
        assertEquals("val-599", manager.getFromMemory("k-599"))
    }

    private fun loadFont(): QueryTTF {
        val stream = javaClass.getResourceAsStream("/web/static/fonts/instrument-sans.ttf")
            ?: error("missing test font resource")
        return stream.use { QueryTTF(it.readBytes()) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun queryTtfMap(
        manager: CacheManager
    ): ConcurrentHashMap<String, Pair<Long, QueryTTF>> {
        val field = CacheManager::class.java.getDeclaredField("queryTTFMap")
        field.isAccessible = true
        return field.get(manager) as ConcurrentHashMap<String, Pair<Long, QueryTTF>>
    }

    private inner class TempAdapter(private val root: Path) : ReaderAdapterInterface {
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

        override suspend fun getStrResponseByRemoteWebview(
            request: RemoteWebviewRequest
        ): StrResponse? = null
    }
}
