package io.legado.app.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipUtilsSecurityTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `validateArchive enforces custom entry count size total and ratio limits`() {
        val twoEntries = writeZip(
            "two.zip",
            linkedMapOf(
                "a.txt" to "1234",
                "b.txt" to "5678"
            )
        )
        assertReason(ZipFailureReason.ENTRY_COUNT) {
            ZipUtils.validateArchive(
                twoEntries,
                limits(maxEntries = 1, maxEntryBytes = 100, maxTotalBytes = 100)
            )
        }

        val oversizedEntry = writeZip("entry.zip", linkedMapOf("a.txt" to "12345"))
        assertReason(ZipFailureReason.ENTRY_SIZE) {
            ZipUtils.validateArchive(
                oversizedEntry,
                limits(maxEntries = 10, maxEntryBytes = 4, maxTotalBytes = 100)
            )
        }

        val oversizedTotal = writeZip(
            "total.zip",
            linkedMapOf(
                "a.txt" to "1234",
                "b.txt" to "5678"
            )
        )
        assertReason(ZipFailureReason.TOTAL_SIZE) {
            ZipUtils.validateArchive(
                oversizedTotal,
                limits(maxEntries = 10, maxEntryBytes = 8, maxTotalBytes = 7)
            )
        }

        val highRatio = writeZip(
            "ratio.zip",
            linkedMapOf("zeros.txt" to "0".repeat(4096))
        )
        assertReason(ZipFailureReason.COMPRESSION_RATIO) {
            ZipUtils.validateArchive(
                highRatio,
                limits(
                    maxEntries = 10,
                    maxEntryBytes = 8192,
                    maxTotalBytes = 8192,
                    maxCompressionRatio = 2,
                    ratioMinBytes = 1
                )
            )
        }
    }

    @Test
    fun `failed extraction preserves existing destination and writes no traversal file`() {
        val zip = writeZip(
            "unsafe.zip",
            linkedMapOf(
                "../escape.txt" to "escape",
                "safe.txt" to "safe"
            )
        )
        val dest = tempDir.resolve("dest").toFile().apply { mkdirs() }
        val sentinel = File(dest, "keep.txt").apply { writeText("keep") }

        val failure = assertThrows(ZipExtractionException::class.java) {
            ZipUtils.unzipFileChecked(zip, dest)
        }

        assertEquals(ZipFailureReason.UNSAFE_PATH, failure.reason)
        assertTrue(sentinel.isFile && sentinel.readText() == "keep")
        assertFalse(tempDir.resolve("escape.txt").toFile().exists())
        assertEquals(listOf("keep.txt"), dest.listFiles()?.map { it.name }?.sorted())
        assertFalse(tempDir.toFile().listFiles().orEmpty().any { it.name.contains(".unzipping-") })
    }

    @Test
    fun `zip entries marked encrypted are rejected before extraction`() {
        val zip = writeZip(
            "encrypted.zip",
            linkedMapOf("secret.txt" to "not-plain-text-for-reader"),
            stored = true
        )
        markEncrypted(zip)

        assertFailure(ZipFailureReason.ENCRYPTED) {
            ZipUtils.validateArchive(zip)
        }
    }

    @Test
    fun `epub font obfuscation is allowed only for declared font resources`() {
        val valid = writeZip(
            "valid-font.epub",
            epubEntries(
                encryptionXml(
                    "http://www.idpf.org/2008/embedding",
                    "OEBPS/Fonts/book.otf"
                )
            )
        )
        ZipUtils.validateEpubArchive(valid)

        val chapter = writeZip(
            "obfuscated-chapter.epub",
            epubEntries(
                encryptionXml(
                    "http://www.idpf.org/2008/embedding",
                    "OEBPS/chapter.xhtml"
                )
            )
        )
        assertFailure(ZipFailureReason.ENCRYPTED) {
            ZipUtils.validateEpubArchive(chapter)
        }

        val missingUri = writeZip(
            "missing-uri.epub",
            epubEntries(
                """
                <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
                            xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
                  <enc:EncryptedData>
                    <enc:EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/>
                    <enc:CipherData/>
                  </enc:EncryptedData>
                </encryption>
                """.trimIndent()
            )
        )
        assertFailure(ZipFailureReason.ENCRYPTED) {
            ZipUtils.validateEpubArchive(missingUri)
        }
    }

    @Test
    fun `epub drm markers are rejected`() {
        val lcp = writeZip(
            "lcp.epub",
            epubEntries().plus("META-INF/license.lcpl" to "{}")
        )
        assertFailure(ZipFailureReason.ENCRYPTED) {
            ZipUtils.validateEpubArchive(lcp)
        }

        val rights = writeZip(
            "rights.epub",
            epubEntries().plus("META-INF/rights.xml" to "<rights/>")
        )
        assertFailure(ZipFailureReason.ENCRYPTED) {
            ZipUtils.validateEpubArchive(rights)
        }
    }

    private fun limits(
        maxEntries: Long = 100,
        maxEntryBytes: Long = 1024,
        maxTotalBytes: Long = 2048,
        maxCompressionRatio: Long = 200,
        ratioMinBytes: Long = 1024
    ) = ZipLimits(
        maxEntries,
        maxEntryBytes,
        maxTotalBytes,
        maxCompressionRatio,
        ratioMinBytes
    )

    private fun assertReason(
        expected: ZipFailureReason,
        block: () -> Unit
    ) {
        val error = assertThrows(ZipExtractionException::class.java, block)
        assertEquals(expected, error.reason, error.message)
    }

    private fun assertFailure(
        expected: ZipFailureReason,
        block: () -> Unit
    ) {
        assertReason(expected, block)
    }

    private fun writeZip(
        name: String,
        entries: Map<String, String>,
        stored: Boolean = false
    ): File {
        val file = tempDir.resolve(name).toFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            if (stored) {
                zip.setMethod(ZipOutputStream.STORED)
            }
            for ((entryName, content) in entries) {
                val bytes = content.toByteArray(Charsets.UTF_8)
                val entry = ZipEntry(entryName)
                if (stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.compressedSize = bytes.size.toLong()
                    entry.crc = CRC32().also { it.update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun markEncrypted(file: File) {
        val bytes = file.readBytes()
        var offset = 0
        while (offset + 10 <= bytes.size) {
            when {
                bytes.hasSignature(offset, 0x04034b50) -> {
                    bytes[offset + 6] = (bytes[offset + 6].toInt() or 1).toByte()
                }
                bytes.hasSignature(offset, 0x02014b50) -> {
                    bytes[offset + 8] = (bytes[offset + 8].toInt() or 1).toByte()
                }
            }
            offset += 1
        }
        file.writeBytes(bytes)
    }

    private fun ByteArray.hasSignature(offset: Int, signature: Int): Boolean {
        return (this[offset].toInt() and 0xff) == (signature and 0xff) &&
            (this[offset + 1].toInt() and 0xff) == ((signature ushr 8) and 0xff) &&
            (this[offset + 2].toInt() and 0xff) == ((signature ushr 16) and 0xff) &&
            (this[offset + 3].toInt() and 0xff) == ((signature ushr 24) and 0xff)
    }

    private fun epubEntries(
        encryptionXml: String? = null
    ): LinkedHashMap<String, String> {
        val entries = linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
            """.trimIndent(),
            "OEBPS/content.opf" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>ZIP 安全测试</dc:title>
                  </metadata>
                  <manifest>
                    <item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/>
                    <item id="font" href="Fonts/book.otf" media-type="font/otf"/>
                  </manifest>
                  <spine><itemref idref="chapter"/></spine>
                </package>
            """.trimIndent(),
            "OEBPS/chapter.xhtml" to "<html><body><p>正文</p></body></html>",
            "OEBPS/Fonts/book.otf" to "font-bytes"
        )
        if (encryptionXml != null) {
            entries["META-INF/encryption.xml"] = encryptionXml
        }
        return entries
    }

    private fun encryptionXml(algorithm: String, uri: String): String {
        return """
            <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
                        xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
              <enc:EncryptedData>
                <enc:EncryptionMethod Algorithm="$algorithm"/>
                <enc:CipherData>
                  <enc:CipherReference URI="$uri"/>
                </enc:CipherData>
              </enc:EncryptedData>
            </encryption>
        """.trimIndent()
    }
}
