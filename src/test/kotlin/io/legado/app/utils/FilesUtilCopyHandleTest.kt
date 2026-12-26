package io.legado.app.utils

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class FilesUtilCopyHandleTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `copy file releases both source and destination handles immediately`() {
        val src = tempDir.resolve("source.bin").toFile()
        val dst = tempDir.resolve("dest.bin").toFile()
        val payload = ByteArray(32 * 1024) { index -> (index % 251).toByte() }
        src.writeBytes(payload)

        assertTrue(FileUtils.copy(src, dst))
        assertArrayEquals(payload, dst.readBytes())

        // On Windows, leaked FileInputStream/FileOutputStream handles block immediate delete/overwrite.
        assertTrue(src.delete(), "source file should not remain locked after FileUtils.copy")
        val overwritten = "overwritten".toByteArray()
        dst.writeBytes(overwritten)
        assertEquals("overwritten", dst.readText())
        assertTrue(dst.delete(), "destination file should not remain locked after FilesUtil.copy")
    }

    @Test
    fun `copy directory copies nested files and releases handles`() {
        val srcDir = tempDir.resolve("srcDir").toFile().apply { mkdirs() }
        val nestedDir = File(srcDir, "sub").apply { mkdirs() }
        val f1 = File(srcDir, "a.txt").apply { writeText("alpha") }
        val f2 = File(nestedDir, "b.txt").apply { writeText("beta") }
        val dstDir = tempDir.resolve("dstDir").toFile()

        assertTrue(FileUtils.copy(srcDir, dstDir))
        assertEquals("alpha", File(dstDir, "a.txt").readText())
        assertEquals("beta", File(dstDir, "sub/b.txt").readText())

        assertTrue(f1.delete())
        assertTrue(f2.delete())
        assertTrue(dstDir.deleteRecursively())
    }

    @Test
    fun `copy returns false when source path does not exist`() {
        val missing = tempDir.resolve("missing.txt").toFile()
        val dst = tempDir.resolve("dst.txt").toFile()
        assertFalse(FileUtils.copy(missing.absolutePath, dst.absolutePath))
        assertFalse(dst.exists())
    }
}
