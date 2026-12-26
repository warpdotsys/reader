package io.legado.app.help

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.adapters.ReaderAdapterInterface
import io.legado.app.data.entities.BaseSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.StrResponse
import io.legado.app.model.DebugLog
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JsExtensionsFileTest {

    @field:TempDir
    lateinit var tempDir: Path

    private lateinit var server: HttpServer
    private lateinit var cacheDir: File
    private lateinit var archiveBytes: ByteArray
    private var originalAdapter: ReaderAdapterInterface? = null
    private val namespace = "js-files-${UUID.randomUUID()}"
    private val requestCounts = ConcurrentHashMap<String, AtomicInteger>()

    private val extensions = object : JsExtensions {
        override val source: BaseSource? = null
        override val userNameSpace: String = namespace
        override val logger: DebugLog? = null
    }

    @BeforeEach
    fun setUp() {
        originalAdapter = ReaderAdapterHelper.getAdapter()
        ReaderAdapterHelper.setAdapter(TempAdapter(tempDir))
        cacheDir = tempDir.resolve("cache").toFile()
        assertTrue(cacheDir.mkdirs() || cacheDir.isDirectory)
        archiveBytes = buildZip(
            "root/first.txt" to "第一".toByteArray(Charsets.UTF_8),
            "root/sub/second.txt" to "第二".toByteArray(Charsets.UTF_8)
        )
        requestCounts.clear()
        server = HttpServer.create(
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0),
            0
        )
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val count = requestCounts.computeIfAbsent(path) { AtomicInteger() }
                .incrementAndGet()
            when (path) {
                "/ttl.js" -> respond(exchange, "ttl:$count".toByteArray(Charsets.UTF_8))
                "/script.js" -> respond(
                    exchange,
                    "exportDefault('loaded:$count');".toByteArray(Charsets.UTF_8)
                )
                "/archive.zip" -> respond(exchange, archiveBytes)
                else -> {
                    val body = "not-found".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(404, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
            }
        }
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.stop(0)
        originalAdapter?.let { ReaderAdapterHelper.setAdapter(it) }
    }

    @Test
    fun `cacheFile reuses cached text and re-fetches after expiry`() {
        val url = baseUrl("/ttl.js")

        assertEquals("ttl:1", extensions.cacheFile(url, 1))
        assertEquals("ttl:1", extensions.cacheFile(url, 1))
        assertEquals(1, requestCounts["/ttl.js"]?.get())

        Thread.sleep(1_250)

        assertEquals("ttl:2", extensions.cacheFile(url, 60))
        assertEquals(2, requestCounts["/ttl.js"]?.get())
    }

    @Test
    fun `importScript reads HTTP and cache-local scripts and rejects blank content`() {
        val url = baseUrl("/script.js")

        assertEquals("exportDefault('loaded:1');", extensions.importScript(url))
        assertEquals("exportDefault('loaded:1');", extensions.importScript(url))
        assertEquals(1, requestCounts["/script.js"]?.get())

        val local = cacheDir.toPath().resolve("scripts").resolve("local.js")
        Files.createDirectories(local.parent)
        Files.writeString(local, "return '本地脚本';", Charsets.UTF_8)
        assertEquals("return '本地脚本';", extensions.importScript("scripts/local.js"))

        val blank = cacheDir.toPath().resolve("scripts").resolve("blank.js")
        Files.writeString(blank, " \n\t", Charsets.UTF_8)
        assertThrows(NoStackTraceException::class.java) {
            extensions.importScript("scripts/blank.js")
        }
        assertThrows(NoStackTraceException::class.java) {
            extensions.importScript("scripts/missing.js")
        }
    }

    @Test
    fun `readFile readTxtFile and deleteFile cover bytes encodings and missing paths`() {
        val binary = ByteArray(256) { it.toByte() }
        cacheDir.resolve("binary.dat").writeBytes(binary)
        assertArrayEquals(binary, extensions.readFile("binary.dat"))
        assertNull(extensions.readFile("missing.dat"))

        cacheDir.resolve("utf8.txt").writeText("中文 UTF-8", Charsets.UTF_8)
        cacheDir.resolve("gbk.txt").writeBytes("中文 GBK".toByteArray(Charset.forName("GBK")))
        assertEquals("中文 UTF-8", extensions.readTxtFile("utf8.txt"))
        assertEquals("中文 GBK", extensions.readTxtFile("gbk.txt", "GBK"))
        assertEquals("", extensions.readTxtFile("missing.txt"))
        assertEquals("", extensions.readTxtFile("missing.txt", "GBK"))

        val toDelete = cacheDir.resolve("delete-me.bin")
        toDelete.writeBytes(binary)
        extensions.deleteFile(toDelete.absolutePath)
        assertFalse(toDelete.exists())
        extensions.deleteFile(toDelete.absolutePath)

        val outside = tempDir.resolve("outside.txt").toFile()
        outside.writeText("缓存目录外文件", Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            extensions.readTxtFile("../outside.txt")
        }
        assertThrows(IllegalArgumentException::class.java) {
            extensions.deleteFile(outside.absolutePath)
        }
        assertTrue(outside.exists())
    }

    @Test
    fun `downloadFile writes and replaces content under the cache directory`() {
        val first = ByteArray(32) { (it * 3).toByte() }
        val second = ByteArray(48) { (255 - it).toByte() }
        val url = "https://example.test/download/book.zip,{\"type\":\"zip\"}"

        val relativePath = extensions.downloadFile(first.toHex(), url)

        assertTrue(relativePath.endsWith(".zip"))
        assertFalse(File(relativePath).isAbsolute)
        assertArrayEquals(first, extensions.readFile(relativePath))
        assertTrue(cacheDir.toPath().resolve(relativePath.trimStart('/', '\\')).toFile().exists())

        assertEquals(relativePath, extensions.downloadFile(second.toHex(), url))
        assertArrayEquals(second, extensions.readFile(relativePath))
        assertEquals("", extensions.downloadFile("00", "https://example.test/no-type"))
    }

    @Test
    fun `unzipFile extracts nested entries and getTxtInFolder reads then cleans them`() {
        val relativeZip = extensions.downloadFile(
            archiveBytes.toHex(),
            "https://example.test/archive.zip,{\"type\":\"zip\"}"
        )
        assertEquals("", extensions.unzipFile(""))

        val folder = extensions.unzipFile(relativeZip)

        assertNotNull(folder)
        assertFalse(
            cacheDir.toPath().resolve(relativeZip.trimStart('/', '\\')).toFile().exists(),
            "解压完成后应删除原始 zip"
        )
        assertEquals("第一\n第二", extensions.getTxtInFolder(folder))
        assertFalse(extensions.getFile(folder).exists())
        assertEquals("", extensions.getTxtInFolder(""))
    }

    @Test
    fun `getZip content readers support hex HTTP and explicit charsets`() {
        val zip = buildZip(
            "text/utf8.txt" to "压缩包 UTF-8".toByteArray(Charsets.UTF_8),
            "text/gbk.txt" to "压缩包 GBK".toByteArray(Charset.forName("GBK")),
            "nested/value.bin" to byteArrayOf(0, 1, 2, 3, 127, -1)
        )
        val hex = zip.toHex()
        val url = baseUrl("/archive.zip")

        assertEquals("压缩包 UTF-8", extensions.getZipStringContent(hex, "text/utf8.txt"))
        assertEquals(
            "压缩包 GBK",
            extensions.getZipStringContent(hex, "text/gbk.txt", "GBK")
        )
        assertEquals(
            "第一",
            extensions.getZipStringContent(url, "root/first.txt", "UTF-8")
        )
        assertArrayEquals(
            byteArrayOf(0, 1, 2, 3, 127, -1),
            extensions.getZipByteArrayContent(hex, "nested/value.bin")
        )
        assertNull(extensions.getZipByteArrayContent(hex, "missing.txt"))
        assertEquals("", extensions.getZipStringContent(hex, "missing.txt"))

        assertEquals(1, requestCounts["/archive.zip"]?.get())
    }

    @Test
    fun `file helpers remain callable through the real script engine binding`() {
        cacheDir.resolve("script-target.txt").writeText("安全脚本可读", Charsets.UTF_8)
        cacheDir.resolve("bytes.bin").writeBytes(byteArrayOf(1, 2, 3))
        val localScript = cacheDir.toPath().resolve("scripts").resolve("local.js")
        Files.createDirectories(localScript.parent)
        Files.writeString(localScript, "return '本脚本';", Charsets.UTF_8)
        val zipPayload = buildZip(
            "entry.txt" to "引擎内 ZIP".toByteArray(Charsets.UTF_8)
        ).toHex()
        val bindings = mapOf(
            "java" to extensions,
            "zipPayload" to zipPayload
        )

        assertEquals(
            "安全脚本可读",
            SafeScriptEngine.eval("java.readTxtFile('script-target.txt')", bindings)
        )
        assertEquals(
            3,
            SafeScriptEngine.eval("java.readFile('bytes.bin').length", bindings)
        )
        assertEquals(
            "return '本脚本';",
            SafeScriptEngine.eval("java.importScript('scripts/local.js')", bindings)
        )
        assertEquals(
            "引擎内 ZIP",
            SafeScriptEngine.eval(
                "java.getZipStringContent(zipPayload, 'entry.txt')",
                bindings
            )
        )
        assertEquals(
            "引擎内 ZIP",
            SafeScriptEngine.eval(
                """
                var file = java.downloadFile(
                    zipPayload,
                    'https://example.test/script.zip,{"type":"zip"}'
                );
                var folder = java.unzipFile(file);
                java.getTxtInFolder(folder);
                """.trimIndent(),
                bindings
            )
        )
    }

    private fun baseUrl(path: String): String {
        return "http://127.0.0.1:${server.address.port}$path"
    }

    private fun respond(exchange: HttpExchange, bytes: ByteArray) {
        exchange.responseHeaders.add("Content-Type", "application/octet-stream")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun ByteArray.toHex(): String {
        return joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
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
    }
}
