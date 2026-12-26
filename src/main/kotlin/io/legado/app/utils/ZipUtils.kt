package io.legado.app.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mu.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.ArrayList
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.use

private val logger = KotlinLogging.logger {}
private val unzipLock = Any()
private val zipDrivePrefix = Regex("^[A-Za-z]:")
private val archiveSchemePattern = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
private const val MAX_ARCHIVE_ENTRY_NAME_LENGTH = 1024

enum class ZipFailureReason {
    UNSAFE_PATH,
    ENTRY_COUNT,
    ENTRY_SIZE,
    TOTAL_SIZE,
    COMPRESSION_RATIO,
    ENCRYPTED,
    CORRUPT
}

class ZipExtractionException(
    val reason: ZipFailureReason,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

data class ZipLimits(
    val maxEntries: Long,
    val maxEntryBytes: Long,
    val maxTotalBytes: Long,
    val maxCompressionRatio: Long,
    val ratioMinBytes: Long
)

private data class DeclaredArchiveStats(
    var entries: Long = 0L,
    var totalBytes: Long = 0L
)

object ZipUtils {

    private val configuredLimits: ZipLimits by lazy {
        ZipLimits(
            maxEntries = readLimitProperty("reader.zip.maxEntries", 8192L, 1L),
            maxEntryBytes = readLimitProperty(
                "reader.zip.maxEntryBytes",
                256L * 1024L * 1024L,
                1L
            ),
            maxTotalBytes = readLimitProperty(
                "reader.zip.maxTotalBytes",
                1024L * 1024L * 1024L,
                1L
            ),
            maxCompressionRatio = readLimitProperty(
                "reader.zip.maxCompressionRatio",
                200L,
                0L
            ),
            ratioMinBytes = readLimitProperty(
                "reader.zip.ratioMinBytes",
                1024L * 1024L,
                1L
            )
        ).also {
            logger.info(
                "ZipUtils limits: maxEntries={}, maxEntryBytes={}, maxTotalBytes={}, maxCompressionRatio={}, ratioMinBytes={}",
                it.maxEntries,
                it.maxEntryBytes,
                it.maxTotalBytes,
                it.maxCompressionRatio,
                it.ratioMinBytes
            )
        }
    }

    fun currentLimits(): ZipLimits = configuredLimits

    private fun readLimitProperty(name: String, default: Long, minimum: Long): Long {
        val raw = System.getProperty(name)?.trim().orEmpty()
        if (raw.isEmpty()) {
            return default
        }
        val parsed = raw.toLongOrNull()
        if (parsed == null || parsed < minimum) {
            logger.warn("ZipUtils ignores invalid {}={}; using {}", name, raw, default)
            return default
        }
        return parsed
    }

    suspend fun zipFiles(srcFiles: Collection<String>, zipFilePath: String): Boolean {
        return zipFiles(srcFiles, zipFilePath, null)
    }

    suspend fun zipFiles(
        srcFilePaths: Collection<String>?,
        zipFilePath: String?,
        comment: String?
    ): Boolean = withContext(Dispatchers.IO) {
        if (srcFilePaths == null || zipFilePath == null) {
            return@withContext false
        }
        ZipOutputStream(FileOutputStream(zipFilePath)).use { zos ->
            for (srcFile in srcFilePaths) {
                if (!zipFile(getFileByPath(srcFile)!!, "", zos, comment)) {
                    return@withContext false
                }
            }
            true
        }
    }

    @Throws(IOException::class)
    @JvmOverloads
    fun zipFiles(
        srcFiles: Collection<File>?,
        zipFile: File?,
        comment: String? = null
    ): Boolean {
        if (srcFiles == null || zipFile == null) {
            return false
        }
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            for (file in srcFiles) {
                if (!zipFile(file, "", zos, comment)) {
                    return false
                }
            }
            return true
        }
    }

    @Throws(IOException::class)
    fun zipFile(srcFilePath: String, zipFilePath: String): Boolean {
        return zipFile(getFileByPath(srcFilePath), getFileByPath(zipFilePath), null)
    }

    @Throws(IOException::class)
    fun zipFile(srcFilePath: String, zipFilePath: String, comment: String): Boolean {
        return zipFile(getFileByPath(srcFilePath), getFileByPath(zipFilePath), comment)
    }

    @Throws(IOException::class)
    @JvmOverloads
    fun zipFile(srcFile: File?, zipFile: File?, comment: String? = null): Boolean {
        if (srcFile == null || zipFile == null) {
            return false
        }
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            return zipFile(srcFile, "", zos, comment)
        }
    }

    @Throws(IOException::class)
    private fun zipFile(
        srcFile: File,
        rootPath: String,
        zos: ZipOutputStream,
        comment: String?
    ): Boolean {
        if (!srcFile.exists()) {
            return true
        }
        val rootPath1 = rootPath + (if (isSpace(rootPath)) "" else File.separator) + srcFile.name
        if (srcFile.isDirectory) {
            val fileList = srcFile.listFiles()
            if (fileList == null || fileList.isEmpty()) {
                val entry = ZipEntry("$rootPath1/")
                entry.comment = comment
                zos.putNextEntry(entry)
                zos.closeEntry()
                return true
            }
            for (file in fileList) {
                if (!zipFile(file, rootPath1, zos, comment)) {
                    return false
                }
            }
            return true
        }
        BufferedInputStream(FileInputStream(srcFile)).use { inputStream ->
            val entry = ZipEntry(rootPath1)
            entry.comment = comment
            zos.putNextEntry(entry)
            val buffer = ByteArray(64 * 1024)
            var length: Int
            while (inputStream.read(buffer).also { length = it } > 0) {
                zos.write(buffer, 0, length)
            }
            zos.closeEntry()
        }
        return true
    }

    @Throws(IOException::class)
    fun unzipFile(zipFilePath: String, destDirPath: String): List<File>? {
        return unzipFileByKeyword(zipFilePath, destDirPath, null)
    }

    @Throws(IOException::class)
    fun unzipFile(zipFile: File, destDir: File): List<File>? {
        return unzipFileByKeyword(zipFile, destDir, null)
    }

    @Throws(IOException::class)
    fun unzipFileByKeyword(
        zipFilePath: String,
        destDirPath: String,
        keyword: String?
    ): List<File>? {
        return unzipFileByKeyword(getFileByPath(zipFilePath), getFileByPath(destDirPath), keyword)
    }

    @Throws(IOException::class)
    fun unzipFileByKeyword(zipFile: File?, destDir: File?, keyword: String?): List<File>? {
        return try {
            unzipFileChecked(zipFile, destDir, keyword)
        } catch (e: Exception) {
            logger.warn("ZipUtils unzip failed: {}", e.toString())
            null
        }
    }

    @Throws(IOException::class)
    fun unzipFileChecked(
        zipFile: File?,
        destDir: File?,
        keyword: String? = null
    ): List<File> {
        if (zipFile == null || !zipFile.isFile) {
            throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "压缩包文件不存在：${zipFile?.path.orEmpty()}"
            )
        }
        if (destDir == null) {
            throw ZipExtractionException(ZipFailureReason.CORRUPT, "缺少解压目标目录")
        }
        val limits = configuredLimits
        validateArchive(zipFile, limits)
        return synchronized(unzipLock) {
            val targetDir = destDir.canonicalFile
            val parentDir = targetDir.parentFile
                ?: throw ZipExtractionException(
                    ZipFailureReason.CORRUPT,
                    "解压目标目录没有父目录：${targetDir.path}"
                )
            if (!parentDir.exists() && !parentDir.mkdirs()) {
                throw ZipExtractionException(
                    ZipFailureReason.CORRUPT,
                    "无法创建解压父目录：${parentDir.path}"
                )
            }
            val tempDir = File(parentDir, ".${targetDir.name}.unzipping-${System.nanoTime()}")
            if (!tempDir.mkdirs()) {
                throw ZipExtractionException(
                    ZipFailureReason.CORRUPT,
                    "无法创建临时解压目录：${tempDir.path}"
                )
            }
            try {
                val stagedFiles = extractZipEntries(zipFile, tempDir, keyword, limits)
                val backupDir = if (targetDir.exists()) {
                    File(parentDir, ".${targetDir.name}.backup-${System.nanoTime()}")
                } else {
                    null
                }
                if (backupDir != null && !targetDir.renameTo(backupDir)) {
                    throw ZipExtractionException(
                        ZipFailureReason.CORRUPT,
                        "无法暂存旧解压目录：${targetDir.path}"
                    )
                }
                if (!moveDirectory(tempDir, targetDir)) {
                    if (backupDir != null && !targetDir.exists()) {
                        backupDir.renameTo(targetDir)
                    }
                    throw ZipExtractionException(
                        ZipFailureReason.CORRUPT,
                        "无法安装解压目录：${targetDir.path}"
                    )
                }
                backupDir?.deleteRecursively()
                stagedFiles.map { File(targetDir, it.relativeTo(tempDir).path) }
            } catch (e: ZipExtractionException) {
                throw e
            } catch (e: ZipException) {
                throw mapZipException(e)
            } catch (e: IOException) {
                throw ZipExtractionException(
                    ZipFailureReason.CORRUPT,
                    "解压失败：${e.message.orEmpty()}",
                    e
                )
            } finally {
                if (tempDir.exists()) {
                    tempDir.deleteRecursively()
                }
            }
        }
    }

    fun isSafeEntryName(entryName: String): Boolean {
        if (entryName.isEmpty() ||
            entryName.length > MAX_ARCHIVE_ENTRY_NAME_LENGTH ||
            entryName.indexOf('\u0000') >= 0
        ) {
            return false
        }
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/") || zipDrivePrefix.containsMatchIn(normalized)) {
            return false
        }
        return normalized.split('/').none { it == ".." }
    }

    @Throws(IOException::class)
    fun validateArchive(
        zipFile: File,
        limits: ZipLimits = configuredLimits
    ) {
        if (!zipFile.isFile) {
            throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "压缩包文件不存在：${zipFile.path}"
            )
        }
        val stats = DeclaredArchiveStats()
        try {
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement() as ZipEntry
                    checkEntryMetadata(entry, limits, stats)
                }
                val ratioEntries = zip.entries()
                while (ratioEntries.hasMoreElements()) {
                    val entry = ratioEntries.nextElement() as ZipEntry
                    if (entry.isDirectory) {
                        continue
                    }
                    checkCompressionRatio(
                        entry.name,
                        entry.size.coerceAtLeast(0L),
                        entry.compressedSize,
                        limits
                    )
                }
            }
        } catch (e: ZipExtractionException) {
            throw e
        } catch (e: ZipException) {
            throw mapZipException(e)
        } catch (e: IOException) {
            throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "无法读取 ZIP 压缩包：${e.message.orEmpty()}",
                e
            )
        }
    }

    private val epubDrmMarkers = setOf(
        "META-INF/rights.xml",
        "META-INF/sinf.xml",
        "META-INF/license.lcpl"
    )

    private val allowedEpubFontMediaTypes = setOf(
        "application/vnd.ms-opentype",
        "application/font-sfnt",
        "application/x-font-ttf",
        "application/x-font-opentype",
        "application/font-woff",
        "application/x-font-woff",
        "font/ttf",
        "font/otf",
        "font/woff",
        "font/woff2"
    )

    @Throws(IOException::class)
    fun validateEpubArchive(zipFile: File, limits: ZipLimits = configuredLimits) {
        validateArchive(zipFile, limits)
        try {
            ZipFile(zipFile).use { zip ->
                if (epubDrmMarkers.any { zip.getEntry(it) != null }) {
                    throw encryptedEpubException()
                }
                val encryptionEntry = zip.getEntry("META-INF/encryption.xml")
                    ?: return
                val xmlBytes = readEntryBytes(
                    zip,
                    encryptionEntry,
                    minOf(limits.maxEntryBytes, 8L * 1024L * 1024L),
                    limits
                )
                val document = Jsoup.parse(
                    String(xmlBytes, Charsets.UTF_8),
                    "",
                    Parser.xmlParser()
                )
                val allElements = document.allElements
                if (allElements.any { it.localTagName() == "encryptedkey" }) {
                    throw encryptedEpubException()
                }
                val encryptedData = allElements.filter {
                    it.localTagName() == "encrypteddata"
                }
                if (encryptedData.isEmpty()) {
                    return
                }
                val declaredFontResources = readDeclaredEpubFontResources(zip, limits)
                for (data in encryptedData) {
                    val method = data.allElements.firstOrNull {
                        it.localTagName() == "encryptionmethod"
                    } ?: throw encryptedEpubException()
                    val algorithm = method.attributeIgnoreCase("Algorithm")
                        .trim()
                        .lowercase(Locale.ROOT)
                    if (algorithm !in allowedEpubFontObfuscationAlgorithms) {
                        throw encryptedEpubException()
                    }
                    val reference = data.allElements.firstOrNull {
                        it.localTagName() == "cipherreference"
                    } ?: throw encryptedEpubException()
                    val referenceUri = reference.attributeIgnoreCase("URI")
                    val targetCandidates = listOfNotNull(
                        normalizeArchivePath(referenceUri),
                        resolveArchivePath("META-INF", referenceUri)
                    )
                    if (targetCandidates.none { it in declaredFontResources }) {
                        throw encryptedEpubException()
                    }
                }
            }
        } catch (e: ZipExtractionException) {
            throw e
        } catch (e: ZipException) {
            throw mapZipException(e)
        } catch (e: IOException) {
            throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "无法校验 EPUB 加密信息：${e.message.orEmpty()}",
                e
            )
        }
    }

    private fun readDeclaredEpubFontResources(
        zip: ZipFile,
        limits: ZipLimits
    ): Set<String> {
        val containerEntry = zip.getEntry("META-INF/container.xml")
            ?: throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "EPUB 缺少 META-INF/container.xml"
            )
        val container = Jsoup.parse(
            String(
                readEntryBytes(
                    zip,
                    containerEntry,
                    minOf(limits.maxEntryBytes, 1024L * 1024L),
                    limits
                ),
                Charsets.UTF_8
            ),
            "",
            Parser.xmlParser()
        )
        val rootFile = container.allElements.firstOrNull {
            it.localTagName() == "rootfile"
        } ?: throw ZipExtractionException(
            ZipFailureReason.CORRUPT,
            "EPUB container.xml 缺少 rootfile"
        )
        val packagePath = normalizeArchivePath(
            rootFile.attributeIgnoreCase("full-path")
        ) ?: throw ZipExtractionException(
            ZipFailureReason.CORRUPT,
            "EPUB rootfile 路径无效"
        )
        val packageEntry = zip.getEntry(packagePath)
            ?: throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "EPUB 缺少 OPF：$packagePath"
            )
        val packageDocument = Jsoup.parse(
            String(
                readEntryBytes(
                    zip,
                    packageEntry,
                    minOf(limits.maxEntryBytes, 4L * 1024L * 1024L),
                    limits
                ),
                Charsets.UTF_8
            ),
            "",
            Parser.xmlParser()
        )
        val packageDir = packagePath.substringBeforeLast('/', "")
        val fonts = LinkedHashSet<String>()
        for (item in packageDocument.allElements) {
            if (item.localTagName() != "item") {
                continue
            }
            val mediaType = item.attributeIgnoreCase("media-type")
                .substringBefore(';')
                .trim()
                .lowercase(Locale.ROOT)
            if (mediaType !in allowedEpubFontMediaTypes) {
                continue
            }
            resolveArchivePath(
                packageDir,
                item.attributeIgnoreCase("href")
            )?.let(fonts::add)
        }
        return fonts
    }

    private fun Element.attributeIgnoreCase(name: String): String {
        return attributes().firstOrNull {
            it.key.equals(name, ignoreCase = true)
        }?.value.orEmpty()
    }

    private fun resolveArchivePath(baseDir: String, raw: String): String? {
        val path = raw.trim().replace('\\', '/')
        if (path.isEmpty() ||
            path.startsWith("//") ||
            archiveSchemePattern.containsMatchIn(path)
        ) {
            return null
        }
        val combined = if (path.startsWith('/')) {
            path.trimStart('/')
        } else if (baseDir.isEmpty()) {
            path
        } else {
            "$baseDir/$path"
        }
        return normalizeArchivePath(combined)
    }

    private fun normalizeArchivePath(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() ||
            trimmed.indexOf('\u0000') >= 0 ||
            trimmed.startsWith("//") ||
            archiveSchemePattern.containsMatchIn(trimmed)
        ) {
            return null
        }
        val withoutSuffix = trimmed
            .substringBefore('#')
            .substringBefore('?')
            .replace('\\', '/')
        if (withoutSuffix.startsWith('/')) {
            return null
        }
        val decoded = runCatching {
            URLDecoder.decode(
                withoutSuffix.replace("+", "%2B"),
                Charsets.UTF_8.name()
            )
        }.getOrDefault(withoutSuffix)
        if (decoded.startsWith('/') || decoded.indexOf('\u0000') >= 0) {
            return null
        }
        val segments = ArrayList<String>()
        for (segment in decoded.replace('\\', '/').split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    if (segments.isEmpty()) {
                        return null
                    }
                    segments.removeAt(segments.lastIndex)
                }
                else -> segments.add(segment)
            }
        }
        val normalized = segments.joinToString("/")
        return normalized.takeIf {
            it.isNotEmpty() && it.length <= MAX_ARCHIVE_ENTRY_NAME_LENGTH
        }
    }

    @Throws(IOException::class)
    fun readEntryBytes(
        zip: ZipFile,
        entry: ZipEntry,
        maxBytes: Long = configuredLimits.maxEntryBytes
    ): ByteArray = readEntryBytes(zip, entry, maxBytes, configuredLimits)

    @Throws(IOException::class)
    private fun readEntryBytes(
        zip: ZipFile,
        entry: ZipEntry,
        maxBytes: Long,
        limits: ZipLimits
    ): ByteArray {
        val cap = maxBytes.coerceAtMost(Int.MAX_VALUE.toLong() - 8L)
        if (entry.size > cap) {
            throw ZipExtractionException(
                ZipFailureReason.ENTRY_SIZE,
                "压缩包条目过大：${entry.name}（${entry.size} B）"
            )
        }
        checkCompressionRatio(
            entry.name,
            entry.size.coerceAtLeast(0L),
            entry.compressedSize,
            limits
        )
        return try {
            val initial = entry.size.coerceIn(1L, 1024L * 1024L).toInt()
            val output = ByteArrayOutputStream(initial)
            BufferedInputStream(zip.getInputStream(entry)).use { input ->
                val buffer = ByteArray(64 * 1024)
                var length: Int
                while (input.read(buffer).also { length = it } > 0) {
                    if (output.size().toLong() + length > cap) {
                        throw ZipExtractionException(
                            ZipFailureReason.ENTRY_SIZE,
                            "压缩包条目解压后过大：${entry.name}"
                        )
                    }
                    output.write(buffer, 0, length)
                }
            }
            output.toByteArray()
        } catch (e: ZipExtractionException) {
            throw e
        } catch (e: ZipException) {
            throw mapZipException(e)
        } catch (e: IOException) {
            throw ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "读取压缩包条目失败：${entry.name}",
                e
            )
        }
    }

    private fun Element.localTagName(): String {
        return tagName().substringAfterLast(':').lowercase(Locale.ROOT)
    }

    private fun encryptedEpubException(): ZipExtractionException {
        return ZipExtractionException(
            ZipFailureReason.ENCRYPTED,
            "EPUB 文件受加密或 DRM 保护，暂不支持打开"
        )
    }

    private val allowedEpubFontObfuscationAlgorithms = setOf(
        "http://www.idpf.org/2008/embedding",
        "http://ns.adobe.com/pdf/enc#rc"
    )

    private fun checkEntryMetadata(
        entry: ZipEntry,
        limits: ZipLimits,
        stats: DeclaredArchiveStats
    ) {
        stats.entries++
        if (stats.entries > limits.maxEntries) {
            throw ZipExtractionException(
                ZipFailureReason.ENTRY_COUNT,
                "压缩包条目过多：超过 ${limits.maxEntries} 个"
            )
        }
        if (!isSafeEntryName(entry.name)) {
            throw ZipExtractionException(
                ZipFailureReason.UNSAFE_PATH,
                "压缩包包含不安全路径：${entry.name}"
            )
        }
        if (entry.isDirectory) {
            return
        }
        val size = entry.size.coerceAtLeast(0L)
        if (size > limits.maxEntryBytes) {
            throw ZipExtractionException(
                ZipFailureReason.ENTRY_SIZE,
                "压缩包单个条目过大：${entry.name}（$size B）"
            )
        }
        if (size > limits.maxTotalBytes - stats.totalBytes) {
            throw ZipExtractionException(
                ZipFailureReason.TOTAL_SIZE,
                "压缩包解压总大小超过 ${limits.maxTotalBytes} B"
            )
        }
        stats.totalBytes += size
    }

    private fun checkCompressionRatio(
        entryName: String,
        uncompressedSize: Long,
        compressedSize: Long,
        limits: ZipLimits
    ) {
        if (limits.maxCompressionRatio <= 0L ||
            uncompressedSize < limits.ratioMinBytes ||
            compressedSize <= 0L
        ) {
            return
        }
        val maxUncompressedSize = if (
            compressedSize > Long.MAX_VALUE / limits.maxCompressionRatio
        ) {
            Long.MAX_VALUE
        } else {
            compressedSize * limits.maxCompressionRatio
        }
        if (uncompressedSize > maxUncompressedSize) {
            throw ZipExtractionException(
                ZipFailureReason.COMPRESSION_RATIO,
                "压缩包条目压缩比异常：$entryName"
            )
        }
    }

    private fun mapZipException(exception: ZipException): ZipExtractionException {
        val message = exception.message.orEmpty()
        val encrypted = message.contains("encrypt", ignoreCase = true) ||
            message.contains("password", ignoreCase = true)
        return if (encrypted) {
            ZipExtractionException(
                ZipFailureReason.ENCRYPTED,
                "ZIP 压缩包已加密，暂不支持打开",
                exception
            )
        } else {
            ZipExtractionException(
                ZipFailureReason.CORRUPT,
                "ZIP 压缩包损坏或格式不受支持",
                exception
            )
        }
    }

    private fun extractZipEntries(
        zipFile: File,
        destDir: File,
        keyword: String?,
        limits: ZipLimits
    ): List<File> {
        val files = ArrayList<File>()
        val filter = keyword?.takeIf { it.isNotBlank() }
        val root = destDir.canonicalFile
        val rootPath = root.toPath()
        var totalExtractedBytes = 0L
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement() as ZipEntry
                val entryName = entry.name
                if (!isSafeEntryName(entryName)) {
                    throw ZipExtractionException(
                        ZipFailureReason.UNSAFE_PATH,
                        "压缩包包含不安全路径：$entryName"
                    )
                }
                if (filter != null && !entryName.contains(filter)) {
                    continue
                }
                val target = File(root, entryName.replace('\\', '/')).canonicalFile
                val targetPath = target.toPath()
                if (targetPath != rootPath && !targetPath.startsWith(rootPath)) {
                    throw ZipExtractionException(
                        ZipFailureReason.UNSAFE_PATH,
                        "压缩包条目逃逸目标目录：$entryName"
                    )
                }
                if (entry.isDirectory) {
                    if (!createOrExistsDir(target)) {
                        throw ZipExtractionException(
                            ZipFailureReason.CORRUPT,
                            "无法创建压缩包目录：$entryName"
                        )
                    }
                    files.add(target)
                    continue
                }
                if (!createOrExistsFile(target)) {
                    throw ZipExtractionException(
                        ZipFailureReason.CORRUPT,
                        "无法创建压缩包文件：$entryName"
                    )
                }
                var entryBytes = 0L
                BufferedInputStream(zip.getInputStream(entry)).use { inputStream ->
                    BufferedOutputStream(FileOutputStream(target)).use { outputStream ->
                        val buffer = ByteArray(64 * 1024)
                        var length: Int
                        while (inputStream.read(buffer).also { length = it } > 0) {
                            entryBytes += length
                            if (entryBytes > limits.maxEntryBytes) {
                                throw ZipExtractionException(
                                    ZipFailureReason.ENTRY_SIZE,
                                    "压缩包单个条目解压后过大：$entryName"
                                )
                            }
                            if (totalExtractedBytes > limits.maxTotalBytes - entryBytes) {
                                throw ZipExtractionException(
                                    ZipFailureReason.TOTAL_SIZE,
                                    "压缩包解压总大小超过 ${limits.maxTotalBytes} B"
                                )
                            }
                            outputStream.write(buffer, 0, length)
                        }
                    }
                }
                checkCompressionRatio(entryName, entryBytes, entry.compressedSize, limits)
                totalExtractedBytes += entryBytes
                files.add(target)
            }
        }
        return files
    }

    private fun moveDirectory(source: File, target: File): Boolean {
        if (source.renameTo(target)) {
            return true
        }
        return try {
            if (!source.copyRecursively(target, overwrite = true)) {
                target.deleteRecursively()
                false
            } else {
                source.deleteRecursively()
            }
        } catch (e: Exception) {
            logger.warn("ZipUtils could not install extracted directory: {}", e.toString())
            target.deleteRecursively()
            false
        }
    }

    @Throws(IOException::class)
    fun getFilesPath(zipFilePath: String): List<String>? {
        return getFilesPath(getFileByPath(zipFilePath))
    }

    @Throws(IOException::class)
    fun getFilesPath(zipFile: File?): List<String>? {
        if (zipFile == null) {
            return null
        }
        val paths = ArrayList<String>()
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entryName = (entries.nextElement() as ZipEntry).name
                if (!isSafeEntryName(entryName)) {
                    logger.error("ZipUtils entryName: $entryName is dangerous!")
                    paths.add(entryName)
                    continue
                }
                paths.add(entryName)
            }
        }
        return paths
    }

    @Throws(IOException::class)
    fun getComments(zipFilePath: String): List<String?>? {
        return getComments(getFileByPath(zipFilePath))
    }

    @Throws(IOException::class)
    fun getComments(zipFile: File?): List<String?>? {
        if (zipFile == null) {
            return null
        }
        val comments = ArrayList<String?>()
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement() as ZipEntry
                comments.add(entry.comment)
            }
        }
        return comments
    }

    private fun createOrExistsDir(file: File?): Boolean {
        return file != null && if (file.exists()) file.isDirectory else file.mkdirs()
    }

    private fun createOrExistsFile(file: File?): Boolean {
        if (file == null) {
            return false
        }
        if (file.exists()) {
            return file.isFile
        }
        if (!createOrExistsDir(file.parentFile)) {
            return false
        }
        return try {
            file.createNewFile()
        } catch (e: IOException) {
            e.printStackTrace()
            false
        }
    }

    private fun getFileByPath(filePath: String?): File? {
        return if (isSpace(filePath)) null else File(filePath)
    }

    private fun isSpace(s: String?): Boolean {
        if (s == null) {
            return true
        }
        for (i in 0 until s.length) {
            if (Character.isWhitespace(s[i])) continue
            return false
        }
        return true
    }
}
