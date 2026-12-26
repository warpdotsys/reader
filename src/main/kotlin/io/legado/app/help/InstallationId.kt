package io.legado.app.help

import io.legado.app.adapters.ReaderAdapterHelper
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Locale

/**
 * Stable installation identity exposed to book-source scripts as androidId().
 *
 * Android returns Settings.Secure.ANDROID_ID: a stable 64-bit hex value for the
 * installed app. Reader has no Android runtime, so we persist an equivalent
 * random 16-hex-digit identifier inside workDir/storage/device instead.
 */
object InstallationId {
    private val validId = Regex("^[0-9a-f]{16}$")
    private val lock = Any()
    private val secureRandom = SecureRandom()

    @Volatile
    private var cached: Pair<String, String>? = null

    fun getOrCreate(): String {
        val directory = File(ReaderAdapterHelper.getAdapter().getWorkDir("storage", "device"))
        return loadOrCreate(File(directory, "android-id"))
    }

    internal fun loadOrCreate(file: File): String {
        val canonical = file.canonicalFile
        synchronized(lock) {
            val current = cached
            if (current != null && current.first == canonical.path && canonical.isFile) {
                return current.second
            }
            val existing = readValid(canonical)
            if (existing != null) {
                cached = canonical.path to existing
                return existing
            }
            val created = newId()
            writeAtomically(canonical, created)
            cached = canonical.path to created
            return created
        }
    }

    internal fun clearCacheForTests() {
        cached = null
    }

    private fun readValid(file: File): String? {
        if (!file.isFile || file.length() <= 0L || file.length() > 32L) return null
        val text = runCatching { file.readText(Charsets.US_ASCII).trim() }.getOrNull() ?: return null
        return text.takeIf(validId::matches)
    }

    private fun newId(): String {
        val bytes = ByteArray(8)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xFF) }
    }

    private fun writeAtomically(file: File, id: String) {
        val parent = file.canonicalFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("无法创建设备标识目录：${parent.absolutePath}")
        }
        val temp = Files.createTempFile(parent.toPath(), ".android-id-", ".tmp")
        try {
            Files.writeString(temp, "$id\n", Charsets.US_ASCII)
            try {
                Files.move(
                    temp,
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            runCatching {
                Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }
}
