package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.entity.User
import com.htmake.reader.license.LicenseService
import com.htmake.reader.utils.toIntOr
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.listFilesRecursively
import com.htmake.reader.utils.replaceFileAtomically
import com.htmake.reader.utils.success
import com.htmake.reader.utils.toDir
import io.legado.app.data.entities.Book
import io.legado.app.exception.TocEmptyException
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.FileUtils
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import mu.KLogger
import mu.KotlinLogging
import java.io.File
import java.net.URLEncoder
import kotlin.coroutines.CoroutineContext

private val logger: KLogger = KotlinLogging.logger { }

/**
 * 文件管理接口：本地书仓 / WebDAV / 存储目录的浏览、上传、下载、增删改，以及备份恢复与导入预览。
 * __FILE_HOME__ 由 [checkAccess] 依据请求参数写入上下文，后续方法都从它取根目录。
 */
class FileController(coroutineContext: CoroutineContext) : BaseController(coroutineContext) {

    suspend fun checkAccess(
        context: RoutingContext,
        isSave: Boolean = false,
        isDelete: Boolean = false
    ): ReturnData? {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = LicenseService.policy(context.request().host())
        context.put("__FILE_HOME__", null)
        var home: String? = null
        if (context.request().method() == HttpMethod.POST) {
            if (context.fileUploads() == null || context.fileUploads().isEmpty()) {
                home = context.bodyAsJson.getString("home") ?: ""
            } else {
                home = context.request().getParam("home") ?: ""
            }
        } else {
            home = context.queryParam("home").firstOrNull() ?: ""
        }
        var userOwnedStorage = false
        when (home) {
            "__WEBDAV__" -> {
                if (!policy.feature("webdav")) {
                    return returnData.setErrorMsg("当前许可证未开启 WebDAV 功能")
                }
                if (appConfig.secure) {
                    val userInfo = context.get<User>("userInfo")
                    if (userInfo == null) {
                        return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
                    }
                    if (!userInfo.enable_webdav) {
                        return returnData.setErrorMsg("未开启webdav功能")
                    }
                }
                userOwnedStorage = true
                context.put("__FILE_HOME__", getUserWebdavHome(context).toDir())
            }
            "__LOCAL_STORE__" -> {
                if (!policy.feature("localStore")) {
                    return returnData.setErrorMsg("当前许可证未开启本地书仓功能")
                }
                if (appConfig.secure) {
                    val userInfo = context.get<User>("userInfo")
                    if (userInfo == null) {
                        return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
                    }
                    if (!userInfo.enable_local_store) {
                        return returnData.setErrorMsg("未开启本地书仓功能")
                    }
                }
                if ((isSave || isDelete) && !checkManagerAuth(context)) {
                    return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
                }
                context.put("__FILE_HOME__", getWorkDir("storage", "localStore").toDir())
            }
            "__HOME__" -> {
                if (!policy.feature("fileManager")) {
                    return returnData.setErrorMsg("当前许可证未开启文件管理功能")
                }
                userOwnedStorage = true
                val userNameSpace = getUserNameSpace(context)
                context.put("__FILE_HOME__", getWorkDir("storage", "data", userNameSpace).toDir())
            }
            "__STORAGE__" -> {
                if (!policy.feature("storageManager")) {
                    return returnData.setErrorMsg("当前许可证未开启存储管理功能")
                }
                if (!checkManagerAuth(context)) {
                    return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
                }
                context.put("__FILE_HOME__", getWorkDir("storage").toDir())
            }
            else -> {
                return returnData.setErrorMsg("非法访问")
            }
        }
        context.put("__FILE_USER_OWNED__", userOwnedStorage)
        logger.info("context.__FILE_HOME__ {}", context.get<Any>("__FILE_HOME__"))
        return null
    }

    suspend fun list(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        var path: String? = null
        if (context.request().method() == HttpMethod.POST) {
            path = context.bodyAsJson.getString("path") ?: ""
        } else {
            path = context.queryParam("path").firstOrNull() ?: ""
        }
        if (path.isEmpty()) {
            path = "/"
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        path = path.toDir(true)
        val file = resolveUnder(File(home), path)
            ?: return returnData.setErrorMsg("路径错误")
        logger.info("file: {} {}", path, file)
        if (!file.exists()) {
            if (path != "/") {
                return returnData.setErrorMsg("路径不存在")
            }
            file.mkdirs()
        }
        if (!file.isDirectory()) {
            return returnData.setErrorMsg("路径不是目录")
        }
        var fileList: MutableList<Map<String, Any?>>? = null
        fileList = arrayListOf()
        file.listFiles().forEach {
            if (!it.name.startsWith(".")) {
                fileList.add(
                    mapOf(
                        "name" to it.name,
                        "size" to it.length(),
                        "path" to it.toString().replace(home, ""),
                        "lastModified" to it.lastModified(),
                        "isDirectory" to it.isDirectory()
                    )
                )
            }
        }
        return returnData.setData(fileList)
    }

    suspend fun upload(context: RoutingContext): ReturnData? {
        val returnData = ReturnData()
        if (context.fileUploads() == null || context.fileUploads().isEmpty()) {
            return returnData.setErrorMsg("请上传文件")
        }
        val checkResult = checkAccess(context, true)
        if (checkResult != null) {
            return checkResult
        }
        val uploadPolicy = LicenseService.policy(context.request().host())
        val uploadBytes = context.fileUploads().sumOf { File(it.uploadedFileName()).length() }
        if (LicenseService.uploadLimitExceeded(uploadPolicy, uploadBytes)) {
            return returnData.setErrorMsg("上传文件超过许可证允许的 ${uploadPolicy.maxUploadSizeMb} MB")
        }
        var path = context.request().getParam("path")
        if (path.isNullOrEmpty()) {
            path = "/"
        }
        path = path.toDir(true)
        var fileList: MutableList<Map<String, Any?>>? = null
        fileList = arrayListOf()
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val homeRoot = File(home)
        val baseDir = resolveUnder(homeRoot, path)
            ?: return returnData.setErrorMsg("路径错误")
        if (baseDir.exists() && !baseDir.isDirectory) {
            return returnData.setErrorMsg("路径不是目录")
        }
        if (!baseDir.exists() && !baseDir.mkdirs() && !baseDir.exists()) {
            return returnData.setErrorMsg("创建目录失败")
        }
        val userNameSpace = getUserNameSpace(context)
        val userOwnedStorage = context.get<Boolean>("__FILE_USER_OWNED__") == true
        context.fileUploads().forEach {
            val file = File(it.uploadedFileName())
            logger.info("uploadFile: {} {} {}", it.uploadedFileName(), it.fileName(), file)
            try {
                if (!file.exists()) {
                    return@forEach
                }
                val fileName = it.fileName()
                    .replace('\\', '/')
                    .substringAfterLast('/')
                if (
                    fileName.isBlank() ||
                    fileName == "." ||
                    fileName == ".." ||
                    fileName.indexOf('\u0000') >= 0
                ) {
                    return returnData.setErrorMsg("文件名不合法")
                }
                val newFile = resolveUnder(
                    homeRoot,
                    "${path.trimEnd('/', '\\')}/$fileName",
                    allowRoot = false
                ) ?: return returnData.setErrorMsg("路径错误")
                val failureMessage = StorageQuotaPolicy.withUserLock(userNameSpace) {
                    if (
                        userOwnedStorage &&
                        StorageQuotaPolicy.exceedsUserStorage(
                            uploadPolicy,
                            File(getWorkDir("storage")),
                            userNameSpace,
                            file.length(),
                            listOf(newFile)
                        )
                    ) {
                        return@withUserLock "存储空间超过许可证允许的 ${uploadPolicy.maxStorageMb} MB"
                    }
                    logger.info("moveTo: {}", newFile)
                    val tempFile = File(
                        newFile.parentFile,
                        ".${newFile.name}.upload-${System.nanoTime()}"
                    )
                    try {
                        if (
                            !file.copyRecursively(tempFile, overwrite = true) ||
                            !replaceFileAtomically(tempFile, newFile)
                        ) {
                            return@withUserLock "上传失败"
                        }
                        fileList.add(
                            mapOf(
                                "name" to newFile.name,
                                "size" to newFile.length(),
                                "path" to newFile.toString().replace(home, ""),
                                "lastModified" to newFile.lastModified(),
                                "isDirectory" to newFile.isDirectory()
                            )
                        )
                        null
                    } finally {
                        if (tempFile.exists()) {
                            tempFile.deleteRecursively()
                        }
                    }
                }
                if (failureMessage != null) {
                    return returnData.setErrorMsg(failureMessage)
                }
            } finally {
                file.deleteRecursively()
            }
        }
        return returnData.setData(fileList)
    }

    suspend fun download(context: RoutingContext) {
        val checkResult = checkAccess(context)
        if (checkResult != null) {
            context.success(checkResult)
            return
        }
        val returnData = ReturnData()
        var path: String? = null
        var stream = 0
        if (context.request().method() == HttpMethod.POST) {
            path = context.bodyAsJson.getString("path") ?: ""
            stream = context.bodyAsJson.getInteger("stream", 0)
        } else {
            path = context.queryParam("path").firstOrNull() ?: ""
            stream = context.queryParam("stream").firstOrNull().toIntOr(0)
        }
        if (path.isEmpty()) {
            context.success(returnData.setErrorMsg("参数错误"))
            return
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            context.success(returnData.setErrorMsg("参数错误"))
            return
        }
        path = path.toDir(true)
        val file = resolveUnder(File(home), path)
            ?: return context.success(returnData.setErrorMsg("路径错误"))
        logger.info("file: {} {}", path, file)
        if (!file.exists() || !file.isFile) {
            context.success(returnData.setErrorMsg("路径不存在"))
            return
        }
        val response = context.response().putHeader("Cache-Control", "86400")
        if (stream <= 0) {
            response.putHeader(
                "Content-Disposition",
                "attachment; filename=" + URLEncoder.encode(file.getName(), "UTF-8")
            )
        }
        response.sendFile(file.toString())
    }

    suspend fun get(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        var path: String? = null
        if (context.request().method() == HttpMethod.POST) {
            path = context.bodyAsJson.getString("path") ?: ""
        } else {
            path = context.queryParam("path").firstOrNull() ?: ""
        }
        if (path.isEmpty()) {
            return returnData.setErrorMsg("参数错误")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        path = path.toDir(true)
        val file = resolveUnder(File(home), path)
            ?: return returnData.setErrorMsg("路径错误")
        logger.info("file: {} {}", path, file)
        if (!file.exists()) {
            return returnData.setErrorMsg("路径不存在")
        }
        if (!file.isFile) {
            return returnData.setErrorMsg("路径不是文件")
        }
        return returnData.setData(file.readText())
    }

    suspend fun save(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context, true)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        var path = context.bodyAsJson.getString("path", "") ?: ""
        var content = context.bodyAsJson.getString("content", "") ?: ""
        if (path.isEmpty()) {
            return returnData.setErrorMsg("参数错误")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        path = path.toDir(true)
        val file = resolveUnder(File(home), path, allowRoot = false)
            ?: return returnData.setErrorMsg("路径错误")
        if (file.isDirectory) {
            return returnData.setErrorMsg("路径不是文件")
        }
        val userNameSpace = getUserNameSpace(context)
        val userOwnedStorage = context.get<Boolean>("__FILE_USER_OWNED__") == true
        return StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                userOwnedStorage
            ) {
                val writePolicy = LicenseService.policy(context.request().host())
                val incomingBytes = content.toByteArray(Charsets.UTF_8).size.toLong()
                if (
                    StorageQuotaPolicy.exceedsUserStorage(
                        writePolicy,
                        File(getWorkDir("storage")),
                        userNameSpace,
                        incomingBytes,
                        listOf(file)
                    )
                ) {
                    return@withUserLock returnData.setErrorMsg(
                        "存储空间超过许可证允许的 ${writePolicy.maxStorageMb} MB"
                    )
                }
            }
            logger.info("file: {} {}", path, file)
            val tempFile = File(
                file.parentFile,
                ".${file.name}.save-${System.nanoTime()}"
            )
            try {
                if (!file.parentFile.exists() && !file.parentFile.mkdirs() && !file.parentFile.exists()) {
                    return@withUserLock returnData.setErrorMsg("创建目录失败")
                }
                tempFile.writeText(content)
                if (!replaceFileAtomically(tempFile, file)) {
                    return@withUserLock returnData.setErrorMsg("保存失败")
                }
            } catch (e: Exception) {
                logger.warn("保存文件失败 {}：{}", file, e.toString())
                return@withUserLock returnData.setErrorMsg("保存失败")
            } finally {
                if (tempFile.exists()) {
                    tempFile.deleteRecursively()
                }
            }
            returnData.setData("")
        }
    }

    suspend fun mkdir(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context, true)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        var path = context.bodyAsJson.getString("path", "") ?: ""
        if (path.isEmpty()) {
            return returnData.setErrorMsg("参数错误")
        }
        var name = context.bodyAsJson.getString("name", "") ?: ""
        if (
            name.isEmpty() ||
            name.startsWith(".") ||
            name.contains('/') ||
            name.contains('\\') ||
            name.indexOf('\u0000') >= 0
        ) {
            return returnData.setErrorMsg("参数错误")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        path = path.toDir(true)
        val homeRoot = File(home)
        val parentDir = resolveUnder(homeRoot, path)
            ?: return returnData.setErrorMsg("路径错误")
        if (parentDir.exists() && !parentDir.isDirectory) {
            return returnData.setErrorMsg("路径不是目录")
        }
        val file = resolveUnder(
            homeRoot,
            "${path.trimEnd('/', '\\')}/$name",
            allowRoot = false
        ) ?: return returnData.setErrorMsg("路径错误")
        logger.info("file: {} {}", path, file)
        if (file.exists()) {
            return returnData.setErrorMsg("路径已存在")
        }
        if (!parentDir.exists() && !parentDir.mkdirs()) {
            return returnData.setErrorMsg("创建目录失败")
        }
        if (!file.mkdirs()) {
            return returnData.setErrorMsg("创建目录失败")
        }
        return returnData.setData("")
    }

    suspend fun delete(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context, false, true)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        var path: String? = null
        if (context.request().method() == HttpMethod.POST) {
            path = context.bodyAsJson.getString("path") ?: ""
        } else {
            path = context.queryParam("path").firstOrNull() ?: ""
        }
        if (path.isEmpty()) {
            return returnData.setErrorMsg("参数错误")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        path = path.toDir(true)
        val file = resolveUnder(File(home), path, allowRoot = false)
            ?: return returnData.setErrorMsg("路径错误")
        logger.info("file: {} {}", path, file)
        if (!file.exists()) {
            return returnData.setErrorMsg("路径不存在")
        }
        file.deleteRecursively()
        return returnData.setData("")
    }

    suspend fun deleteMulti(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context, false, true)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        val paths = context.bodyAsJson.getJsonArray("path")
        if (paths == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val homeRoot = File(home)
        val targets = arrayListOf<File>()
        paths.forEach {
            val filePath = it as String? ?: ""
            if (filePath.isNotEmpty()) {
                val file = resolveUnder(
                    homeRoot,
                    filePath.toDir(true),
                    allowRoot = false
                ) ?: return returnData.setErrorMsg("路径错误")
                targets.add(file)
            }
        }
        targets.forEach { file ->
            if (file.exists()) {
                file.deleteRecursively()
            }
        }
        return returnData.setData("")
    }

    suspend fun importPreview(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        val policy = LicenseService.policy(context.request().host())
        if (!policy.feature("localImport") || !policy.feature("localBook")) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍导入")
        }
        var paths = context.bodyAsJson.getJsonArray("path")
        if (paths == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val homeRoot = File(home).canonicalFile
        val rootDir = getWorkDir().trimEnd(File.separatorChar) + File.separator
        val rootPath = File(rootDir).canonicalFile.toPath()
        var fileList: MutableList<Map<String, Any?>>? = null
        fileList = arrayListOf()
        val userNameSpace = getUserNameSpace(context)
        paths.forEach {
            val path = it as String? ?: ""
            if (path.isNotEmpty()) {
                val file = resolveUnder(homeRoot, path)
                    ?: return returnData.setErrorMsg("路径错误")
                logger.info("localFile: {} {}", path, file)
                if (file.exists() && !file.isDirectory()) {
                    val fileName = file.name
                    val ext = getFileExt(fileName)
                    if (ext != "txt" && ext != "epub" && ext != "umd" && ext != "cbz" && ext != "pdf") {
                        return returnData.setErrorMsg("不支持导入" + ext + "格式的书籍文件")
                    }
                    val formatFeature = when (ext.lowercase()) {
                        "txt", "umd" -> "formatTxt"
                        "epub" -> "formatEpub"
                        "pdf" -> "formatPdf"
                        "cbz" -> "formatCbz"
                        else -> null
                    }
                    if (formatFeature != null && !policy.feature(formatFeature)) {
                        return returnData.setErrorMsg("当前许可证未开启 ${ext.uppercase()} 格式导入")
                    }
                    val resolvedPath = file.toPath()
                    if (!resolvedPath.startsWith(rootPath)) {
                        return returnData.setErrorMsg("路径错误")
                    }
                    val relativePath = rootPath.relativize(resolvedPath).toString()
                    logger.info("rootDir: {} path: {}", rootDir, path)
                    logger.info("relative path: {}", relativePath)
                    val url = relativePath.replace("\\", "/")
                    val book = Book.initLocalBook(url, relativePath, rootDir, userNameSpace)
                    book.setUserNameSpace(userNameSpace)
                    logger.info("book {}", book)
                    try {
                        val chapters = LocalBook.getChapterList(book)
                        fileList.add(mapOf("book" to book, "chapters" to chapters))
                    } catch (e: TocEmptyException) {
                        fileList.add(mapOf("book" to book, "chapters" to arrayListOf<Any>()))
                    }
                }
            }
        }
        return returnData.setData(fileList)
    }

    suspend fun restore(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("localBackup")) {
            return returnData.setErrorMsg("当前许可证未开启本地备份恢复")
        }
        var path: String? = null
        if (context.request().method() == HttpMethod.POST) {
            path = context.bodyAsJson.getString("path") ?: ""
        } else {
            path = context.queryParam("path").firstOrNull() ?: ""
        }
        if (path.isEmpty()) {
            path = "/"
        }
        val ext = getFileExt(path)
        if (ext != "zip") {
            return returnData.setErrorMsg("路径不是zip备份文件")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        val file = resolveUnder(File(home), path, allowRoot = false)
            ?: return returnData.setErrorMsg("路径错误")
        logger.info("file: {} {}", path, file)
        if (!file.exists() || !file.isFile) {
            return returnData.setErrorMsg("路径不存在")
        }
        val bookController = BookController(coroutineContext)
        if (
            !bookController.syncFromWebdav(
                file.toString(),
                getUserNameSpace(context),
                LicenseService.policy(context.request().host())
            )
        ) {
            return returnData.setErrorMsg("恢复失败")
        }
        return returnData.setData("")
    }

    suspend fun parse(context: RoutingContext): ReturnData? {
        val checkResult = checkAccess(context)
        if (checkResult != null) {
            return checkResult
        }
        val returnData = ReturnData()
        val policy = LicenseService.policy(context.request().host())
        if (!policy.feature("localBook")) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍功能")
        }
        val home = context.get<String>("__FILE_HOME__")
        if (home == null) {
            return returnData.setErrorMsg("参数错误")
        }
        var path: String? = null
        var import = 0
        if (context.request().method() == HttpMethod.POST) {
            path = context.bodyAsJson.getString("path") ?: ""
            import = context.bodyAsJson.getInteger("import", 0)
        } else {
            path = context.queryParam("path").firstOrNull() ?: ""
            import = context.queryParam("import").firstOrNull().toIntOr(0)
        }
        if (import > 0 && !policy.feature("localImport")) {
            return returnData.setErrorMsg("当前许可证未开启本地书籍导入")
        }
        if (path.isEmpty()) {
            path = "/"
        }
        val file = resolveUnder(File(home), path)
            ?: return returnData.setErrorMsg("路径错误")
        logger.info("file: {} {}", path, file)
        if (!file.exists()) {
            return returnData.setErrorMsg("路径不存在")
        }
        if (!file.isDirectory()) {
            return returnData.setErrorMsg("路径不是目录")
        }
        var fileList: MutableList<Map<String, Any?>>? = null
        fileList = arrayListOf()
        var userNameSpace: String? = null
        userNameSpace = getUserNameSpace(context)
        var rootDir = getWorkDir()
        if (!rootDir.endsWith(File.separator)) {
            rootDir = rootDir + File.separator
        }
        val bookController = BookController(coroutineContext)
        file.listFilesRecursively().forEach {
            if (!it.name.startsWith(".") && it.isFile) {
                val fileName = it.name
                val ext = getFileExt(fileName)
                when (ext) {
                    "txt", "pdf", "epub", "cbz", "umd" -> {
                        val formatFeature = when (ext.lowercase()) {
                            "txt", "umd" -> "formatTxt"
                            "pdf" -> "formatPdf"
                            "epub" -> "formatEpub"
                            "cbz" -> "formatCbz"
                            else -> null
                        }
                        if (formatFeature != null && !policy.feature(formatFeature)) {
                            return returnData.setErrorMsg("当前许可证未开启 ${ext.uppercase()} 格式")
                        }
                        var relativePath = it.path
                        logger.debug("rootDir: {} path: {}", rootDir, path)
                        if (relativePath.startsWith(rootDir)) {
                            relativePath = relativePath.replaceFirst(rootDir, "")
                        }
                        logger.debug("relative path: {}", relativePath)
                        val url = relativePath.replace("\\", "/")
                        val book = Book.initLocalBook(url, relativePath, rootDir, userNameSpace ?: "")
                        book.setUserNameSpace(userNameSpace)
                        logger.debug("book {}", book)
                        if (import > 0) {
                            val result = bookController.saveBookToShelf(book, userNameSpace, context)
                            if (result.second == null && result.first.isInShelf) {
                                fileList.add(mapOf("name" to it.name))
                            }
                        } else {
                            fileList.add(
                                mapOf(
                                    "name" to it.name,
                                    "size" to it.length(),
                                    "path" to it.toString().replaceFirst(home, ""),
                                    "lastModified" to it.lastModified(),
                                    "book" to book
                                )
                            )
                        }
                    }
                }
            }
        }
        return returnData.setData(fileList)
    }
}
