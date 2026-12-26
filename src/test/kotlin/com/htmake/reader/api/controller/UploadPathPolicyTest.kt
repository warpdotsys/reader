package com.htmake.reader.api.controller

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class UploadPathPolicyTest {

    @TempDir
    lateinit var tempDir: Path

    private val assetsRoot: File
        get() = tempDir.toFile()

    @Test
    fun `missing category defaults to images inside the user assets root`() {
        val target = UploadPathPolicy.resolve(assetsRoot, null, "cover.PNG")

        assertNotNull(target)
        assertEquals("images", target!!.category)
        assertEquals("cover.PNG", target.fileName)
        assertEquals(
            File(assetsRoot, "images/cover.PNG").canonicalPath,
            target.file.canonicalPath
        )
    }

    @Test
    fun `category is trimmed and client supplied directory prefixes are discarded`() {
        val target = UploadPathPolicy.resolve(
            assetsRoot,
            " covers ",
            "C:\\fakepath\\cover.jpg"
        )

        assertNotNull(target)
        assertEquals("covers", target!!.category)
        assertEquals("cover.jpg", target.fileName)
        assertEquals(
            File(assetsRoot, "covers/cover.jpg").canonicalPath,
            target.file.canonicalPath
        )
    }

    @Test
    fun `unsafe categories are rejected`() {
        for (category in listOf(
            "../outside",
            "images/../../outside",
            "..\\outside",
            ".",
            "..",
            ".hidden",
            "a/b",
            "a\\b",
            "images\u0000x",
            "images:stream",
            "CON",
            "com1.backup",
            "covers."
        )) {
            assertNull(
                UploadPathPolicy.resolve(assetsRoot, category, "cover.jpg"),
                "category should be rejected: $category"
            )
        }
    }

    @Test
    fun `invalid filenames are rejected`() {
        for (fileName in listOf(
            "",
            "   ",
            ".",
            "..",
            "\u0000",
            "folder/..",
            "cover.jpg:stream",
            "CON",
            "nul.txt",
            "COM1.log",
            "LPT9",
            "cover.jpg.",
            "cover.jpg "
        )) {
            assertNull(
                UploadPathPolicy.resolve(assetsRoot, "covers", fileName),
                "filename should be rejected: $fileName"
            )
        }
    }

    @Test
    fun `prefixed traversal filename is reduced to a basename still under root`() {
        val rootPath = assetsRoot.canonicalFile.toPath()
        val target = UploadPathPolicy.resolve(
            assetsRoot,
            "covers",
            "../../outside/evil.png"
        )

        assertNotNull(target)
        assertEquals("evil.png", target!!.fileName)
        assertTrue(target.file.toPath().startsWith(rootPath))
        assertEquals(
            File(assetsRoot, "covers/evil.png").canonicalPath,
            target.file.canonicalPath
        )
        assertFalse(target.file.toPath().startsWith(File(assetsRoot, "outside").toPath()))
    }
}
