package com.htmake.reader.utils

import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.htmake.reader.config.AppConfig
import com.htmake.reader.entity.MongoFile
import com.mongodb.WriteConcern
import com.mongodb.client.MongoCollection
import com.mongodb.client.model.Filters
import com.mongodb.client.model.ReplaceOptions
import io.legado.app.data.entities.Book
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.MapDeserializerDoubleAsIntFix
import io.legado.app.utils.ZipUtils
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import mu.KLogger
import mu.KotlinLogging
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.FileReader
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.Socket
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReadWriteLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.net.ssl.SSLSocketFactory
import kotlin.jvm.internal.Reflection
import kotlin.random.Random
import kotlin.reflect.KMutableProperty
import kotlin.reflect.full.memberProperties

private const val MAX_CACHE_SIZE = 1000

val logger: KLogger = KotlinLogging.logger {}

val gson = GsonBuilder()
    .registerTypeAdapter(object : TypeToken<Map<String, Any>>() {}.type, MapDeserializerDoubleAsIntFix())
    .registerTypeAdapter(Int::class.javaPrimitiveType, IntTypeAdapter())
    .registerTypeAdapter(Long::class.javaPrimitiveType, LongTypeAdapter())
    .disableHtmlEscaping()
    .create()

val prettyGson = GsonBuilder()
    .registerTypeAdapter(object : TypeToken<Map<String, Any>>() {}.type, MapDeserializerDoubleAsIntFix())
    .registerTypeAdapter(Int::class.javaPrimitiveType, IntTypeAdapter())
    .registerTypeAdapter(Long::class.javaPrimitiveType, LongTypeAdapter())
    .disableHtmlEscaping()
    .setPrettyPrinting()
    .create()

var storageFinalPath: String = ""

var workDirPath: String = ""

var workDirInit: Boolean = false

private val lockMap = object : LinkedHashMap<String, ReadWriteLock>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ReadWriteLock>?): Boolean {
        return size > MAX_CACHE_SIZE
    }
}

private fun getStorageLock(file: File): ReadWriteLock {
    val key = file.canonicalFile.path
    return synchronized(lockMap) {
        lockMap.getOrPut(key) {
            ReentrantReadWriteLock()
        }
    }
}

fun <T> withStorageReadLock(file: File, block: () -> T): T {
    val lock = getStorageLock(file)
    var acquired = false
    try {
        acquired = lock.readLock().tryLock(10L, TimeUnit.SECONDS)
        if (!acquired) {
            throw Exception("读取文件超时: " + file.absolutePath)
        }
        return block()
    } finally {
        if (acquired) {
            lock.readLock().unlock()
        }
    }
}

fun String.url(): String {
    if (startsWith("//")) {
        return "http:$this".toHttpUrl().toString()
    }
    if (startsWith("http")) {
        return toHttpUrl().toString()
    }
    return this
}

fun String.toDir(absolute: Boolean = false): String {
    var path = this
    if (path.endsWith("/")) {
        path = path.substring(0, path.length - 1)
    }
    if (absolute && !path.startsWith("/")) {
        path = "/$path"
    }
    return path
}

fun File.deleteRecursively() {
    if (exists()) {
        if (isFile) {
            delete()
        } else {
            this.listFiles().forEach {
                it.deleteRecursively()
            }
            delete()
        }
    }
}

fun File.listFilesRecursively(): List<File> {
    val list = arrayListOf<File>()
    if (exists()) {
        if (isFile) {
            list.add(this)
        } else {
            this.listFiles().forEach {
                list.add(it)
                if (it.isDirectory) {
                    list.addAll(it.listFilesRecursively())
                }
            }
        }
    }
    return list
}

fun File.unzip(descDir: String): Boolean {
    if (!exists()) {
        return false
    }
    return ZipUtils.unzipFile(this, File(descDir)) != null
}

fun File.zip(zipFilePath: String): Boolean {
    if (!exists()) {
        return false
    }
    if (isDirectory) {
        val files = listFiles()
        val filesList = files.toList()
        return zip(filesList, zipFilePath)
    }
    return zip(arrayListOf(this), zipFilePath)
}

fun zip(files: List<File>, zipFilePath: String): Boolean {
    if (files.isEmpty()) {
        return false
    }
    val zipFile = createFile(zipFilePath)
    val buffer = ByteArray(8192)
    return try {
        ZipOutputStream(FileOutputStream(zipFile)).use { zipOutputStream ->
            for (file in files) {
                if (!file.exists()) {
                    continue
                }
                zipOutputStream.putNextEntry(ZipEntry(file.name))
                java.io.FileInputStream(file).use { inputStream ->
                    var len: Int
                    while (inputStream.read(buffer).also { len = it } > 0) {
                        zipOutputStream.write(buffer, 0, len)
                    }
                }
                zipOutputStream.closeEntry()
            }
        }
        true
    } catch (e: Exception) {
        logger.error("压缩文件失败: {}", zipFilePath, e)
        false
    }
}

fun createDir(filePath: String): File {
    logger.debug("createDir filePath {}", filePath)
    val file = File(filePath)
    if (!file.exists()) {
        file.mkdirs()
    }
    return file
}

fun createFile(filePath: String): File {
    logger.debug("createFile filePath {}", filePath)
    val file = File(filePath)
    val parentFile = file.parentFile!!
    if (!parentFile.exists()) {
        parentFile.mkdirs()
    }
    if (!file.exists()) {
        file.createNewFile()
    }
    return file
}

fun getWorkDir(subPath: String = ""): String {
    if (!workDirInit && workDirPath.isEmpty()) {
        val appConfig = SpringContextUtils.getBean("appConfig", AppConfig::class.java)
        if (appConfig != null) {
            if (appConfig.workDir.length > 0 && appConfig.workDir != ".") {
                val workDirFile = File(appConfig.workDir)
                if (workDirFile.exists() && !workDirFile.isDirectory) {
                    logger.error("reader.app.workDir={} is not a directory", appConfig.workDir)
                } else {
                    if (!workDirFile.exists()) {
                        logger.info("reader.app.workDir={} not exists, creating", appConfig.workDir)
                        workDirFile.mkdirs()
                    }
                    workDirPath = workDirFile.absolutePath
                }
            }
        }
        if (workDirPath.isEmpty()) {
            val osName = System.getProperty("os.name")
            val currentDir = System.getProperty("user.dir")
            logger.info("osName: {} currentDir: {}", osName, currentDir)
            if (osName!!.startsWith("Mac OS", true)) {
                if (!currentDir!!.startsWith("/Users/")) {
                    workDirPath = Paths.get(System.getProperty("user.home"), ".reader").toString()
                } else {
                    workDirPath = currentDir
                }
            } else {
                workDirPath = currentDir
            }
        }
        logger.info("Using workdir: {}", workDirPath)
        workDirInit = true
    }
    val path = Paths.get(workDirPath, subPath)
    return path.toString()
}

fun getWorkDir(vararg subDirFiles: String): String {
    return getWorkDir(getRelativePath(*subDirFiles))
}

fun getRelativePath(vararg subDirFiles: String): String {
    val path = StringBuilder("")
    subDirFiles.forEach {
        if (it.isNotEmpty()) {
            path.append(File.separator).append(it)
        }
    }
    return path.toString().let {
        if (it.startsWith("/")) {
            it.substring(1)
        } else {
            it
        }
    }
}

fun getStoragePath(): String {
    if (storageFinalPath.isNotEmpty()) {
        return storageFinalPath
    }
    var storagePath = ""
    val appConfig = SpringContextUtils.getBean("appConfig", AppConfig::class.java)
    if (appConfig != null) {
        storagePath = getWorkDir("storage")
        storageFinalPath = storagePath
    } else {
        storagePath = File("storage").path
    }
    logger.info("Using storagePath: {}", storagePath)
    return storagePath
}

/**
 * 移动文件，ATOMIC_MOVE 失败时退回普通移动。
 *
 * 为什么要这个：/storage 是 Docker Desktop 的 gRPC-FUSE 绑定挂载
 * （宿主机 D:/reader-data/storage）。在这种挂载上，原子重命名会偶发失败
 * （不是每次都失败，所以平时看着好好的，偶尔就报一次）。失败后整个
 * saveStorage 抛异常，往上冒成用户看到的：
 *
 *     获取章节目录失败！
 *     java.lang.Exception: 保存文件失败: /storage/data/.../xxx.json
 *
 * 原子语义拿不到就退一步用普通移动 —— 内容照样写进去，不会让一次
 * 偶发的文件系统限制把整个目录加载搞失败。
 */
private fun moveWithFallback(
    from: java.nio.file.Path,
    to: java.nio.file.Path,
    replaceExisting: Boolean = false
) {
    val backoffMs = longArrayOf(0L, 30L, 60L, 120L)
    var lastError: Exception? = null
    for ((attempt, delayMs) in backoffMs.withIndex()) {
        if (delayMs > 0L) {
            Thread.sleep(delayMs)
        }
        try {
            if (attempt == 0) {
                if (replaceExisting) {
                    Files.move(
                        from,
                        to,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                    )
                } else {
                    Files.move(from, to, StandardCopyOption.ATOMIC_MOVE)
                }
            } else {
                if (replaceExisting) {
                    Files.move(from, to, StandardCopyOption.REPLACE_EXISTING)
                } else {
                    Files.move(from, to)
                }
            }
            return
        } catch (e: Exception) {
            lastError = e
            if (attempt == 0) {
                logger.warn(
                    "ATOMIC_MOVE 失败，退回普通移动: {} -> {} ({})",
                    from, to, e.message
                )
            }
            val retryable = e is java.nio.file.FileSystemException
            if (!retryable && attempt > 0) {
                throw e
            }
        }
    }
    throw lastError!!
}

fun replaceFileAtomically(source: File, target: File): Boolean {
    if (source == target) {
        return true
    }
    return try {
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false
        }
        moveWithFallback(source.toPath(), target.toPath(), replaceExisting = true)
        true
    } catch (e: Exception) {
        logger.warn("原子替换文件失败 {} -> {}：{}", source, target, e.toString())
        false
    }
}

fun saveStorage(vararg name: String, value: Any, pretty: Boolean = false, ext: String = ".json") {
    val toJson = when {
        value is String -> value
        value is JsonObject || value is JsonArray -> value.toString()
        pretty -> {
            prettyGson.toJson(value)
        }
        else -> {
            gson.toJson(value)
        }
    }
    val storagePath = getStoragePath()
    val storageDir = File(storagePath)
    if (!storageDir.exists()) {
        storageDir.mkdirs()
    }
    /*
     * 取**文件名**，不是「最后一个参数」。
     *
     * 调用方有时把带目录的部分整个塞进最后一个参数：
     *     saveStorage("data", userNameSpace, "手术直播间_真熊初墨/bookSource", value = …)
     * 这时 name.last() 是 "手术直播间_真熊初墨/bookSource"。
     *
     * 主文件路径恰好还是对的（getRelativePath 会把它拼回去），但 saveStorage 里
     *     Paths.get(file.parentFile.path, "$filename.backup.json")
     * 会变成 …/手术直播间_真熊初墨/手术直播间_真熊初墨/bookSource.backup.json
     * ——目录重复一层，moveWithFallback 抛 NoSuchFileException。
     *
     * 实测后果：换源直接失败，报「保存文件失败: …/手术直播间_真熊初墨/bookSource.json」。
     * 凡是书名里带目录结构的书，换源功能全废。
     *
     * 三处（saveStorage / getStorageFile / getStorage）一起改，读和写必须用同一个
     * 文件名口径，否则存进去的和读出来的对不上。
     */
    val filename = File(name.last()).name
    val path = getRelativePath(*name.copyOfRange(0, name.size - 1), "$filename$ext")
    val file = File(storagePath + File.separator + path)
    logger.info("Save file to storage name: {} path: {}", name, file.absoluteFile)
    if (!file.parentFile.exists()) {
        file.parentFile.mkdirs()
    }
    val lock = getStorageLock(file)
    var acquired = false
    /*
     * tmp 提到 try 外面 —— 保存中途失败时要在 catch 里把它删掉。
     *
     * 原来 tmp 是 try 里的局部变量，一旦 createTempFile 之后任何一步抛异常
     * （最典型的就是 gRPC-FUSE 挂载上 ATOMIC_MOVE 偶发失败），这个临时文件
     * 就永远留在磁盘上了。实测 /storage/data 下已经堆了 **13104 个 .temp、
     * 合计 3.1 GB**，最早的是 10 个月前。
     */
    var tmp: java.nio.file.Path? = null
    try {
        acquired = lock.writeLock().tryLock(10L, TimeUnit.SECONDS)
        if (!acquired) {
            throw Exception("保存文件超时: " + file.absolutePath)
        }
        tmp = Files.createTempFile(Paths.get(file.parentFile.path).toAbsolutePath(), file.name, ".temp")
        Files.write(tmp, toJson.toByteArray(Charsets.UTF_8))
        val filePath = Paths.get(file.path)
        val backupPath = Paths.get(file.parentFile.path, "$filename.backup.json").toAbsolutePath()
        if (Files.exists(filePath)) {
            Files.copy(filePath, backupPath, StandardCopyOption.REPLACE_EXISTING)
        }
        moveWithFallback(tmp, filePath, replaceExisting = true)
        Files.deleteIfExists(tmp)
        if (filename.length >= 32) {
            Files.deleteIfExists(backupPath)
        }
        if ("users".equals(filename)) {
            val userCount = countOccurrences(toJson, "username")
            val verifyKeyPath = getRelativePath(*name.copyOfRange(0, name.size - 1), ".$filename.key")
            val verifyKeyFile = File(storagePath + File.separator + verifyKeyPath)
            if (!verifyKeyFile.exists()) {
                verifyKeyFile.createNewFile()
            }
            val md5Encode = MD5Utils.md5Encode("userCount=$userCount").toString()
            verifyKeyFile.writeText(md5Encode.substring(md5Encode.length - 16))
        }
        MongoStorageMirror.schedule(path, toJson)
    } catch (e: Exception) {
        logger.error("保存文件失败: ", e)
        /* 失败时把临时文件删掉，别留在磁盘上占空间 */
        try {
            tmp?.let { Files.deleteIfExists(it) }
        } catch (ignore: Exception) {
            // 清理失败就算了，不能盖掉真正的错误
        }
        /*
         * 同 getStorage：原来把原因盖掉了。
         * 实测过一次「换源直接失败，报保存文件失败」，
         * 真实原因是 moveWithFallback 的 NoSuchFileException（目录重复一层）。
         * 保留原因，下次一眼就能看出来。
         */
        val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        throw Exception("保存文件失败: " + file.absolutePath + "（" + reason + "）")
    } finally {
        if (acquired) {
            lock.writeLock().unlock()
        }
    }
}

fun getStorageFile(vararg name: String, ext: String = ".json"): File {
    val storagePath = getStoragePath()
    val storageDir = File(storagePath)
    if (!storageDir.exists()) {
        storageDir.mkdirs()
    }
    /*
     * 取**文件名**，不是「最后一个参数」。
     *
     * 调用方有时把带目录的部分整个塞进最后一个参数：
     *     saveStorage("data", userNameSpace, "手术直播间_真熊初墨/bookSource", value = …)
     * 这时 name.last() 是 "手术直播间_真熊初墨/bookSource"。
     *
     * 主文件路径恰好还是对的（getRelativePath 会把它拼回去），但 saveStorage 里
     *     Paths.get(file.parentFile.path, "$filename.backup.json")
     * 会变成 …/手术直播间_真熊初墨/手术直播间_真熊初墨/bookSource.backup.json
     * ——目录重复一层，moveWithFallback 抛 NoSuchFileException。
     *
     * 实测后果：换源直接失败，报「保存文件失败: …/手术直播间_真熊初墨/bookSource.json」。
     * 凡是书名里带目录结构的书，换源功能全废。
     *
     * 三处（saveStorage / getStorageFile / getStorage）一起改，读和写必须用同一个
     * 文件名口径，否则存进去的和读出来的对不上。
     */
    val filename = File(name.last()).name
    val path = getRelativePath(*name.copyOfRange(0, name.size - 1), "$filename$ext")
    return File(storagePath + File.separator + path)
}

fun getStorage(vararg name: String, ext: String = ".json"): String? {
    val storagePath = getStoragePath()
    /*
     * 取**文件名**，不是「最后一个参数」。
     *
     * 调用方有时把带目录的部分整个塞进最后一个参数：
     *     saveStorage("data", userNameSpace, "手术直播间_真熊初墨/bookSource", value = …)
     * 这时 name.last() 是 "手术直播间_真熊初墨/bookSource"。
     *
     * 主文件路径恰好还是对的（getRelativePath 会把它拼回去），但 saveStorage 里
     *     Paths.get(file.parentFile.path, "$filename.backup.json")
     * 会变成 …/手术直播间_真熊初墨/手术直播间_真熊初墨/bookSource.backup.json
     * ——目录重复一层，moveWithFallback 抛 NoSuchFileException。
     *
     * 实测后果：换源直接失败，报「保存文件失败: …/手术直播间_真熊初墨/bookSource.json」。
     * 凡是书名里带目录结构的书，换源功能全废。
     *
     * 三处（saveStorage / getStorageFile / getStorage）一起改，读和写必须用同一个
     * 文件名口径，否则存进去的和读出来的对不上。
     */
    val filename = File(name.last()).name
    val path = getRelativePath(*name.copyOfRange(0, name.size - 1), "$filename$ext")
    val file = getStorageFile(*name, ext = ext)
    logger.info("Read file from storage name: {} path: {}", name, file.absoluteFile)
    if (!file.exists()) {
        return readMongoFile(path)?.also { content ->
            if (content.isNotEmpty()) {
                if (!file.parentFile.exists()) {
                    file.parentFile.mkdirs()
                }
                file.createNewFile()
                file.writeText(content)
            }
        }
    }
    val lock = getStorageLock(file)
    var content = ""
    var acquired = false
    try {
        acquired = lock.readLock().tryLock(10L, TimeUnit.SECONDS)
        if (!acquired) {
            throw Exception("读取文件超时: " + file.absolutePath)
        }
        val reader = FileReader(file)
        try {
            content = reader.readText()
            if (content.isEmpty()) {
                return readMongoFile(path)?.also { content ->
                    if (content.isNotEmpty()) {
                        if (!file.parentFile.exists()) {
                            file.parentFile.mkdirs()
                        }
                        file.createNewFile()
                        file.writeText(content)
                    }
                } ?: content
            }
            if ("users".equals(filename)) {
                val verifyKeyPath = getRelativePath(*name.copyOfRange(0, name.size - 1), ".$filename.key")
                val verifyKeyFile = File(storagePath + File.separator + verifyKeyPath)
                if (verifyKeyFile.exists()) {
                    val verifyKeyContent = verifyKeyFile.readText()
                    val userCount = countOccurrences(content, "username")
                    val md5Encode = MD5Utils.md5Encode("userCount=$userCount").toString()
                    if (verifyKeyContent != md5Encode.substring(md5Encode.length - 16)) {
                        throw Exception("用户数据被篡改，请联系开发者修复")
                    }
                }
            }
        } finally {
            reader.close()
        }
    } catch (e: Exception) {
        logger.error("读取文件失败: ", e)
        /*
         * 原来这里把原因整个盖掉了：
         *
         *     throw Exception("读取文件失败: " + file.absolutePath)
         *
         * 上面的 try 里至少有三类完全不同的失败：
         *   - 读锁 10 秒超时（"读取文件超时"）
         *   - users.json 的完整性校验不通过（"用户数据被篡改，请联系开发者修复"）
         *   - 真正的 IO 错误
         *
         * 三者被统一成「读取文件失败: /storage/data/users.json」，
         * 日志里看不出是哪一类，用户看到的也只是一句「服务器处理这个请求时出错了」。
         *
         * 实测：2026-12-02 08:35 出现过一次，事后查校验键又是对的 ——
         * 说明是瞬时的，但当时完全没有线索能判断是哪一类。
         *
         * 保留原因，格式：读取文件失败: <path>（<原因>）
         */
        val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        throw Exception("读取文件失败: " + file.absolutePath + "（" + reason + "）")
    } finally {
        if (acquired) {
            lock.readLock().unlock()
        }
    }
    return content
}

fun getMongoFileStorage(): MongoCollection<MongoFile>? {
    val appConfig = SpringContextUtils.getBean("appConfig", AppConfig::class.java)
    return MongoManager.fileStorage(appConfig.mongoDbName, "storage")
}

internal fun normalizeMongoFilePath(path: String): String =
    path.replace('\\', '/').trimStart('/')

internal fun mongoFilePathCandidates(path: String): List<String> {
    val normalized = normalizeMongoFilePath(path)
    if (normalized.isEmpty()) {
        return emptyList()
    }
    val rawTrimmed = path.trimStart('/')
    return linkedSetOf(
        normalized,
        path,
        normalized.replace('/', '\\'),
        rawTrimmed,
        rawTrimmed.replace('\\', '/'),
        rawTrimmed.replace('/', '\\')
    ).filter { it.isNotEmpty() }
}

private fun findMongoFile(
    collection: MongoCollection<MongoFile>,
    candidates: List<String>
): MongoFile? {
    for (candidate in candidates) {
        val doc = collection.find(Filters.eq("path", candidate)).first()
        if (doc != null) {
            return doc
        }
    }
    return null
}

fun readMongoFile(path: String): String? {
    if (!MongoManager.isInit()) {
        return null
    }
    return try {
        val candidates = mongoFilePathCandidates(path)
        val collection = getMongoFileStorage()
        if (candidates.isNotEmpty() && collection != null) {
            logger.info("Get mongoFile {}", candidates.first())
            findMongoFile(collection, candidates)?.content
        } else {
            null
        }
    } catch (e: Exception) {
        logger.warn("Get mongoFile {} failed: {}", normalizeMongoFilePath(path), e.message)
        null
    }
}

fun saveMongoFile(
    path: String,
    content: String,
    durable: Boolean = false,
    revision: Long = MongoStorageMirror.nextRevision()
): Boolean {
    if (!MongoManager.isInit()) {
        return false
    }
    val normalized = normalizeMongoFilePath(path)
    if (normalized.isEmpty()) {
        return false
    }
    return try {
        val baseCollection = getMongoFileStorage() ?: return false
        val collection = baseCollection.withWriteConcern(
            if (durable) WriteConcern.JOURNALED else WriteConcern.ACKNOWLEDGED
        )
        val candidates = mongoFilePathCandidates(path)
        val existing = findMongoFile(collection, candidates)
        if (existing != null && existing.updated_at > revision) {
            logger.info(
                "Skip stale mongoFile {} existingRevision={} incomingRevision={}",
                normalized, existing.updated_at, revision
            )
            return true
        }
        val effectiveRevision = maxOf(revision, (existing?.updated_at ?: 0L) + 1L)
        val doc = MongoFile(
            path = normalized,
            content = content,
            created_at = existing?.created_at ?: effectiveRevision,
            updated_at = effectiveRevision
        )
        logger.info("Save mongoFile {}", normalized)
        val result = collection.replaceOne(
            Filters.eq("path", normalized),
            doc,
            ReplaceOptions().upsert(true)
        )
        val saved = result.wasAcknowledged() &&
            (result.matchedCount > 0L || result.modifiedCount > 0L || result.upsertedId != null)
        if (!saved) {
            logger.warn("Save mongoFile {} was not acknowledged", normalized)
            return false
        }
        for (legacyPath in candidates) {
            if (legacyPath == normalized) continue
            try {
                collection.deleteOne(Filters.eq("path", legacyPath))
            } catch (e: Exception) {
                logger.warn("Cleanup legacy mongoFile {} failed: {}", legacyPath, e.message)
            }
        }
        true
    } catch (e: Exception) {
        logger.warn("Save mongoFile {} failed: {}", normalized, e.message)
        false
    }
}
fun countOccurrences(str: String, subStr: String): Int {
    var count = 0
    var startIndex = 0
    while (startIndex < str.length) {
        val index = str.indexOf(subStr, startIndex)
        if (index != -1) {
            count++
            startIndex = index + subStr.length
        } else {
            break
        }
    }
    return count
}

fun asJsonArray(value: Any?): JsonArray? {
    if (value is JsonArray) {
        return value
    }
    if (value is String) {
        try {
            return JsonArray(value)
        } catch (e: Exception) {
            logger.warn(
                "解析 JSON 数组失败: error={}, length={}",
                e.javaClass.simpleName,
                value.length
            )
            throw e
        }
    }
    return null
}

fun parseJsonStringList(
    file: File,
    fields: Set<String>? = null,
    exclude: Set<String>? = null,
    startIndex: Int = 0,
    endIndex: Int = Int.MAX_VALUE,
    checkNotEmpty: Set<String>? = null,
    filter: ((ObjectNode) -> Boolean)? = null,
    booleanFields: Set<String>? = null
): JsonArray? {
    if (!file.exists()) {
        return null
    }
    try {
        val objectMapper = ObjectMapper()
        val factory = objectMapper.factory
        val resultList = JsonArray()
        var currentIndex = 0
        currentIndex = -1
        factory.createParser(file).use { parser ->
            if (parser.nextToken() == JsonToken.START_ARRAY) {
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    if (parser.currentToken() != JsonToken.START_OBJECT) {
                        continue
                    }
                    if (fields.isNullOrEmpty()) {
                        if (filter == null) {
                            if (++currentIndex < startIndex) {
                                parser.skipChildren()
                                continue
                            }
                            if (currentIndex > endIndex) {
                                break
                            }
                            val jsonNode: JsonNode = parser.readValueAsTree()
                            val objectNode = jsonNode as ObjectNode
                            if (!exclude.isNullOrEmpty()) {
                                exclude.forEach {
                                    objectNode.remove(it)
                                }
                            }
                            resultList.add(objectNode.toString())
                        } else {
                            val jsonNode: JsonNode = parser.readValueAsTree()
                            val objectNode = jsonNode as ObjectNode
                            if (filter.invoke(objectNode)) {
                                currentIndex++
                            }
                            if (currentIndex < startIndex) {
                                continue
                            }
                            if (currentIndex > endIndex) {
                                break
                            }
                            resultList.add(objectNode.toString())
                        }
                    } else {
                        if (++currentIndex < startIndex) {
                            parser.skipChildren()
                            continue
                        }
                        if (currentIndex > endIndex) {
                            break
                        }
                        val item = JsonObject()
                        while (parser.nextToken() != JsonToken.END_OBJECT) {
                            val fieldName = parser.currentName
                            parser.nextToken()
                            if (booleanFields != null && booleanFields.contains(fieldName)) {
                                val value = when (parser.currentToken) {
                                    JsonToken.VALUE_TRUE -> true
                                    JsonToken.VALUE_FALSE -> false
                                    else -> parser.valueAsString.toBoolean()
                                }
                                item.put(fieldName, value)
                                continue
                            }
                            if (fields.contains(fieldName)) {
                                item.put(fieldName, parser.valueAsString)
                                continue
                            }
                            if (checkNotEmpty != null && checkNotEmpty.contains(fieldName)) {
                                item.put(fieldName, !parser.valueAsString.isNullOrEmpty())
                                continue
                            }
                            parser.skipChildren()
                        }
                        resultList.add(item.toString())
                    }
                }
            }
        }
        return resultList
    } catch (e: Exception) {
        logger.error("解析文件内容出错: {}  文件: \n{}", e, file)
        throw e
    }
}

fun asJsonObject(value: Any?): JsonObject? {
    if (value is JsonObject) {
        return value
    }
    if (value is String) {
        try {
            return JsonObject(value)
        } catch (e: Exception) {
            logger.warn(
                "解析 JSON 对象失败: error={}, length={}",
                e.javaClass.simpleName,
                value.length
            )
            throw e
        }
    }
    return null
}

fun <T> T.serializeToMap(): Map<String, Any> = convert()

fun <T> T.toMap(): Map<String, Any> = convert()

inline fun <reified T> Map<String, Any>.toDataClass(): T = convert()

inline fun <I, reified O> I.convert(): O {
    val json = if (this is String) this else gson.toJson(this)
    return gson.fromJson(json, object : TypeToken<O>() {}.type)
}

inline fun <T> Class<T>.arrayType(): Class<Any> {
    return java.lang.reflect.Array.newInstance(this, 0).javaClass
}

fun <R> readInstanceProperty(instance: Any, propertyName: String): R {
    val property = Reflection.getOrCreateKotlinClass(instance.javaClass).memberProperties.first {
        it.name == propertyName
    }
    return property.get(instance) as R
}

fun setInstanceProperty(instance: Any, propertyName: String, propertyValue: Any) {
    val property = Reflection.getOrCreateKotlinClass(instance.javaClass).memberProperties.first {
        it.name == propertyName
    }
    if (property is KMutableProperty<*>) {
        property.setter.call(instance, propertyValue)
    }
}

fun Book.fillData(newBook: Book, keys: List<String>): Book {
    keys.let {
        for (key in it) {
            val current: String = readInstanceProperty(this, key)
            if (current.isNullOrEmpty()) {
                val cacheValue: String = readInstanceProperty(newBook, key)
                if (!cacheValue.isNullOrEmpty()) {
                    setInstanceProperty(this, key, cacheValue)
                }
            }
        }
    }
    return this
}

fun getRandomString(length: Int): String {
    val allowedChars = "ABCDEFGHIJKLMNOPQRSTUVWXTZabcdefghiklmnopqrstuvwxyz0123456789"
    return (1..length).map { allowedChars.random() }.joinToString("")
}

fun genEncryptedPassword(password: String, salt: String): String {
    return MD5Utils.md5Encode(MD5Utils.md5Encode(password + salt) + salt).toString()
}

fun jsonEncode(value: Any, pretty: Boolean = false): String {
    if (pretty) {
        return prettyGson.toJson(value)
    }
    return gson.toJson(value)
}

fun File.deepListFiles(allowExtensions: Array<String>?): List<File> {
    val fileList = arrayListOf<File>()
    this.listFiles().forEach {
        if (it.isDirectory) {
            fileList.addAll(it.deepListFiles(allowExtensions))
        } else {
            val extension = FileUtils.getExtension(it.name)
            if (allowExtensions?.contentDeepToString()?.contains(extension) != true && allowExtensions != null) {
                return@forEach
            }
            fileList.add(it)
        }
    }
    return fileList
}

fun getTraceId(): String {
    return UUID.randomUUID().toString().subSequence(0, 8).toString()
}

/**
 * 查询参数转 Int，非法值不抛异常。
 *
 * 全项目原来有 30 处这么写：
 *     context.queryParam("page").firstOrNull().toIntOr(1)
 * 看起来 `?:` 是兜底，其实 **toInt() 在 elvis 之前就抛了** ——
 * 只要有人手改地址栏（`?page=abc`）或者参数被截断（`?simple=1?accessToken=…`），
 * 接口直接 500，抛一句
 *     java.lang.NumberFormatException: For input string: "abc"
 * 用户看到的是这串 Java 异常，而不是「参数不对，用默认值」。
 */
fun String?.toIntOr(default: Int): Int = this?.trim()?.toIntOrNull() ?: default
