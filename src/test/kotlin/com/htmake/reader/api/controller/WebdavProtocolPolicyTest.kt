package com.htmake.reader.api.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class WebdavProtocolPolicyTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `depth headers follow propfind lock and copy rules`() {
        assertEquals("infinity", WebdavProtocolPolicy.normalizePropfindDepth(null))
        assertEquals("0", WebdavProtocolPolicy.normalizePropfindDepth("0"))
        assertEquals("1", WebdavProtocolPolicy.normalizePropfindDepth(" 1 "))
        assertEquals("infinity", WebdavProtocolPolicy.normalizePropfindDepth("INFINITY"))
        assertNull(WebdavProtocolPolicy.normalizePropfindDepth("2"))

        assertEquals("0", WebdavProtocolPolicy.normalizeLockDepth(null, isCollection = false))
        assertEquals("0", WebdavProtocolPolicy.normalizeLockDepth("infinity", isCollection = false))
        assertEquals("infinity", WebdavProtocolPolicy.normalizeLockDepth(null, isCollection = true))
        assertEquals("0", WebdavProtocolPolicy.normalizeLockDepth("0", isCollection = true))
        assertNull(WebdavProtocolPolicy.normalizeLockDepth("1", isCollection = true))

        assertEquals("infinity", WebdavProtocolPolicy.normalizeCopyDepth(null))
        assertEquals("0", WebdavProtocolPolicy.normalizeCopyDepth("0"))
        assertEquals("infinity", WebdavProtocolPolicy.normalizeCopyDepth("infinity"))
        assertNull(WebdavProtocolPolicy.normalizeCopyDepth("1"))
    }

    @Test
    fun `timeout prefers finite seconds and caps infinite or excessive requests`() {
        assertEquals(120_000L, WebdavProtocolPolicy.parseTimeoutMillis("Infinite, Second-120"))
        assertEquals(604_800_000L, WebdavProtocolPolicy.parseTimeoutMillis("Infinite"))
        assertEquals(1_000L, WebdavProtocolPolicy.parseTimeoutMillis("Second-0"))
        assertEquals(604_800_000L, WebdavProtocolPolicy.parseTimeoutMillis("Second-99999999"))
        assertEquals(3_600_000L, WebdavProtocolPolicy.parseTimeoutMillis(null))
    }

    @Test
    fun `http dates round trip and etag or mime metadata changes with the file`() {
        val file = File(tempDir.toFile(), "sample.epub")
        file.writeBytes("one".toByteArray())
        val timestamp = WebdavProtocolPolicy.parseHttpDate("Thu, 24 Dec 2026 03:27:32 GMT")
        assertEquals(1_798_082_852_000L, timestamp)
        assertEquals("Thu, 24 Dec 2026 03:27:32 GMT", WebdavProtocolPolicy.formatHttpDate(timestamp!!))

        file.setLastModified(timestamp)
        val firstEtag = WebdavProtocolPolicy.etag(file)
        assertTrue(firstEtag.startsWith("\"") && firstEtag.endsWith("\""))
        assertEquals("application/epub+zip", WebdavProtocolPolicy.contentType(file))
        assertEquals("text/plain; charset=utf-8", WebdavProtocolPolicy.contentType(File(tempDir.toFile(), "a.txt")))
        assertEquals("application/octet-stream", WebdavProtocolPolicy.contentType(File(tempDir.toFile(), "unknown.r92bin")))

        file.writeBytes("two-longer-content".toByteArray())
        file.setLastModified(timestamp + 1000)
        assertNotEquals(firstEtag, WebdavProtocolPolicy.etag(file))
        assertEquals("00000020", WebdavProtocolPolicy.win32FileAttributes(file))
        assertEquals("00000010", WebdavProtocolPolicy.win32FileAttributes(tempDir.toFile()))
    }
}