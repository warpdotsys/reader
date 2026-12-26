package com.htmake.reader.api.controller

import com.htmake.reader.license.LicensePayload
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class StorageQuotaPolicyTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `storage projection counts namespace files and credits only replaced targets`() {
        val root = tempDir.resolve("storage").toFile().apply { mkdirs() }
        val userDir = File(root, "data/alice").apply { mkdirs() }
        val existing = File(userDir, "existing.bin").apply { writeBytes(ByteArray(600 * 1024)) }
        val sharedDir = File(root, "assets/fonts").apply { mkdirs() }
        File(sharedDir, "shared.woff2").writeBytes(ByteArray(4 * 1024 * 1024))

        val policy = LicensePayload(maxStorageMb = 1)
        assertEquals(600L * 1024L, StorageQuotaPolicy.userStorageBytes(root, "alice"))

        val under = StorageQuotaPolicy.project(policy, root, "alice", incomingBytes = 400L * 1024L)
        assertEquals(1000L * 1024L, under.projectedBytes)
        assertFalse(under.exceeded)

        val over = StorageQuotaPolicy.project(policy, root, "alice", incomingBytes = 500L * 1024L)
        assertEquals(1100L * 1024L, over.projectedBytes)
        assertTrue(over.exceeded)

        val replacement = StorageQuotaPolicy.project(
            policy,
            root,
            "alice",
            incomingBytes = 700L * 1024L,
            replacedTargets = listOf(existing)
        )
        assertEquals(700L * 1024L, replacement.projectedBytes)
        assertFalse(replacement.exceeded)
    }

    @Test
    fun `zero limit disables quota and invalid namespace cannot escape storage roots`() {
        val root = tempDir.resolve("storage").toFile().apply { mkdirs() }
        assertFalse(
            StorageQuotaPolicy.exceedsUserStorage(
                LicensePayload(maxStorageMb = 0),
                root,
                "alice",
                incomingBytes = Long.MAX_VALUE / 4
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            StorageQuotaPolicy.userStorageBytes(root, "../outside")
        }
    }

    @Test
    fun `per-user quota lock serializes check and write and is reentrant`() {
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val completed = AtomicInteger()
        val started = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (0 until 24).map {
                pool.submit {
                    started.await(5, TimeUnit.SECONDS)
                    StorageQuotaPolicy.withUserLock("alice") {
                        val current = active.incrementAndGet()
                        maxActive.accumulateAndGet(current, ::maxOf)
                        Thread.sleep(2)
                        StorageQuotaPolicy.withUserLock("alice") {
                            completed.incrementAndGet()
                        }
                        active.decrementAndGet()
                    }
                }
            }
            started.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, maxActive.get())
        assertEquals(24, completed.get())
    }
}
