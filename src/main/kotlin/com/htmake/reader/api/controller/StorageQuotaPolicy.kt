package com.htmake.reader.api.controller

import com.htmake.reader.license.LicensePayload
import com.htmake.reader.license.LicenseService
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

internal data class StorageProjection(
    val currentBytes: Long,
    val incomingBytes: Long,
    val replacedBytes: Long,
    val projectedBytes: Long,
    val limitBytes: Long
) {
    val exceeded: Boolean
        get() = limitBytes > 0L && projectedBytes > limitBytes
}

/**
 * The license field maxStorageMb is a per-user limit. Only namespace-owned
 * roots are aggregated for that user:
 *
 * - storage/data/<namespace> (books, archives, WebDAV home, user JSON, caches)
 * - storage/assets/<namespace> (book imports, uploads, covers, exports)
 * - storage/cache/bookChaptersCache/<namespace>
 * - storage/cache/invalidBookSourceCache/<namespace>
 *
 * Shared deployment assets (for example storage/cache/bookCoverCache,
 * storage/assets/fonts and storage/localStore) are not charged to one user.
 */
internal object StorageQuotaPolicy {
    private const val BYTES_PER_MB = 1024L * 1024L
    private val userLocks = ConcurrentHashMap<String, ReentrantLock>()

    /**
     * 配额判断与落盘必须处在同一用户临界区；只给 read/check 加锁无法阻止
     * 多路请求在看到同一个旧占用值后同时写入。ReentrantLock 允许同一请求在
     * 临界区内继续调用其它 quota helper（例如恢复/缓存流程）。
     */
    fun <T> withUserLock(userNameSpace: String, block: () -> T): T {
        val key = userNameSpace.ifBlank { "default" }
        val lock = userLocks.computeIfAbsent(key) { ReentrantLock() }
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }

    fun userRoots(storageRoot: File, userNameSpace: String): List<File> {
        val namespace = userNameSpace.ifBlank { "default" }
        require(SafePathSegment.isValid(namespace)) { "非法用户名空间" }
        return listOf(
            File(storageRoot, "data/$namespace"),
            File(storageRoot, "assets/$namespace"),
            File(storageRoot, "cache/bookChaptersCache/$namespace"),
            File(storageRoot, "cache/invalidBookSourceCache/$namespace")
        )
    }

    fun bytes(roots: Collection<File>): Long {
        val seen = HashSet<String>()
        var total = 0L
        for (root in roots) {
            if (!seen.add(canonicalKey(root))) continue
            total += LicenseService.directorySizeBytes(root)
        }
        return total
    }

    fun userStorageBytes(storageRoot: File, userNameSpace: String): Long =
        bytes(userRoots(storageRoot, userNameSpace))

    fun usedBytes(target: File): Long {
        if (!target.exists()) return 0L
        if (Files.isSymbolicLink(target.toPath())) return 0L
        return if (target.isFile) {
            target.length().coerceAtLeast(0L)
        } else {
            LicenseService.directorySizeBytes(target)
        }
    }

    fun replacedBytes(targets: Collection<File>): Long {
        val seen = HashSet<String>()
        var total = 0L
        for (target in targets) {
            if (!seen.add(canonicalKey(target))) continue
            total += usedBytes(target)
        }
        return total
    }

    fun project(
        policy: LicensePayload,
        storageRoot: File,
        userNameSpace: String,
        incomingBytes: Long = 0L,
        replacedTargets: Collection<File> = emptyList()
    ): StorageProjection {
        return projectFromCurrent(
            policy = policy,
            currentBytes = userStorageBytes(storageRoot, userNameSpace),
            incomingBytes = incomingBytes,
            replacedTargets = replacedTargets
        )
    }

    fun projectFromCurrent(
        policy: LicensePayload,
        currentBytes: Long,
        incomingBytes: Long = 0L,
        replacedTargets: Collection<File> = emptyList()
    ): StorageProjection {
        val current = currentBytes.coerceAtLeast(0L)
        val incoming = incomingBytes.coerceAtLeast(0L)
        val replaced = replacedBytes(replacedTargets)
        val projected = (current + incoming - replaced).coerceAtLeast(0L)
        val limit = policy.maxStorageMb.takeIf { it > 0 }
            ?.toLong()
            ?.times(BYTES_PER_MB)
            ?: 0L
        return StorageProjection(current, incoming, replaced, projected, limit)
    }

    fun exceedsUserStorage(
        policy: LicensePayload,
        storageRoot: File,
        userNameSpace: String,
        incomingBytes: Long = 0L,
        replacedTargets: Collection<File> = emptyList()
    ): Boolean = project(
        policy,
        storageRoot,
        userNameSpace,
        incomingBytes,
        replacedTargets
    ).exceeded

    private fun canonicalKey(file: File): String {
        return try {
            file.canonicalPath
        } catch (_: Exception) {
            file.absoluteFile.normalize().path
        }
    }
}
