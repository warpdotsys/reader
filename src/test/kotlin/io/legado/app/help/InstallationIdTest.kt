package io.legado.app.help

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class InstallationIdTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `installation id is stable and persisted as android compatible hex`() {
        InstallationId.clearCacheForTests()
        val file = tempDir.resolve("device/android-id").toFile()

        val first = InstallationId.loadOrCreate(file)
        val second = InstallationId.loadOrCreate(file)

        assertTrue(Regex("^[0-9a-f]{16}$").matches(first), first)
        assertEquals(first, second)
        assertEquals(first, file.readText(Charsets.US_ASCII).trim())
    }

    @Test
    fun `corrupt id is repaired and different files are isolated`() {
        InstallationId.clearCacheForTests()
        val corrupt = tempDir.resolve("corrupt/android-id").toFile().apply {
            parentFile.mkdirs()
            writeText("not-an-android-id\n")
        }
        val repaired = InstallationId.loadOrCreate(corrupt)
        val other = InstallationId.loadOrCreate(tempDir.resolve("other/android-id").toFile())

        assertTrue(Regex("^[0-9a-f]{16}$").matches(repaired), repaired)
        assertEquals(repaired, corrupt.readText().trim())
        assertNotEquals(repaired, other)
    }

    @Test
    fun `concurrent first use returns one identifier`() {
        InstallationId.clearCacheForTests()
        val file = tempDir.resolve("concurrent/android-id").toFile()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = pool.invokeAll((1..16).map {
                Callable { InstallationId.loadOrCreate(file) }
            }).map { it.get() }
            assertEquals(1, results.toSet().size, results.toString())
        } finally {
            pool.shutdownNow()
        }
    }
}
