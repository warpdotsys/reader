package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.license.DefaultUserPolicy
import com.htmake.reader.license.LicenseService
import com.htmake.reader.license.UserLimitDecision
import com.htmake.reader.entity.User
import com.htmake.reader.utils.asJsonObject
import com.htmake.reader.utils.deleteRecursively
import com.htmake.reader.utils.genEncryptedPassword
import com.htmake.reader.utils.getRandomString
import com.htmake.reader.utils.getStorage
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.listFilesRecursively
import com.htmake.reader.utils.saveStorage
import com.htmake.reader.utils.success
import com.htmake.reader.utils.toDataClass
import com.htmake.reader.utils.toMap
import io.vertx.core.http.HttpMethod
import io.vertx.core.json.Json
import io.vertx.core.json.JsonArray
import io.vertx.ext.web.RoutingContext
import kotlinx.coroutines.CoroutineScope
import mu.KLogger
import mu.KotlinLogging
import java.io.File
import java.net.URLEncoder
import kotlin.coroutines.CoroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.text.Regex
import kotlin.text.RegexOption

private val logger: KLogger = KotlinLogging.logger { }

class UserController(coroutineContext: CoroutineContext) : BaseController(coroutineContext) {

    private fun getUserLimit(context: RoutingContext): Int {
        return LicenseService.userLimit(LicenseService.policy(context.request().host()))
    }

    suspend fun login(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        val username = context.bodyAsJson.getString("username", "") ?: ""
        val password = context.bodyAsJson.getString("password", "") ?: ""
        val isLogin = context.bodyAsJson.getBoolean("isLogin", false) ?: false
        if (username.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入用户名")
        }
        if (password.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入密码")
        }
        var userMap: MutableMap<String, Map<String, Any>> = linkedMapOf()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
        }
        val existedUser = userMap.getOrDefault(username, null)
        if (existedUser == null) {
            if (isLogin) {
                return returnData.setErrorMsg("用户不存在")
            }
            val policy = LicenseService.policy(context.request().host())
            if (!policy.feature("allowSelfRegistration")) {
                return returnData.setErrorMsg("当前许可证未开启自助注册")
            }
            if (username.length < 5) {
                return returnData.setErrorMsg("用户名不能低于5位")
            }
            val minPasswordLength = LicenseService.effectiveMinPasswordLength(policy, appConfig)
            if (password.length < minPasswordLength) {
                return returnData.setErrorMsg("密码不能低于${minPasswordLength}位")
            }
            if (username.equals("default")) {
                return returnData.setErrorMsg("用户名不能为非法字符")
            }
            val usernameReg = Regex("[a-z0-9]+", RegexOption.IGNORE_CASE)
            if (!usernameReg.matches(username)) {
                return returnData.setErrorMsg("用户名只能由字母和数字组成")
            }
            val inviteRequired = policy.feature("inviteRequired") || appConfig.inviteCode.isNotEmpty()
            if (inviteRequired) {
                if (appConfig.inviteCode.isEmpty()) {
                    return returnData.setErrorMsg("当前策略要求邀请码，但管理员尚未配置邀请码")
                }
                val code = context.bodyAsJson.getString("code") ?: ""
                if (code.isNullOrEmpty()) {
                    return returnData.setErrorMsg("请输入邀请码")
                }
                if (!appConfig.inviteCode.equals(code)) {
                    return returnData.setErrorMsg("邀请码错误")
                }
            }
            val userLimit = getUserLimit(context)
            if (userMap.keys.size >= userLimit) {
                return returnData.setErrorMsg("超过用户数上限")
            }
            val salt = getRandomString(8)
            val passwordEncrypted = genEncryptedPassword(password, salt)
            val newUser = User(username, passwordEncrypted, salt)
            newUser.enable_webdav = policy.defaultUserEnableWebdav && policy.feature("webdav")
            newUser.enable_local_store = policy.defaultUserEnableLocalStore && policy.feature("localStore")
            newUser.enable_book_source = policy.defaultUserEnableBookSource && policy.feature("bookSource")
            newUser.enable_rss_source = policy.defaultUserEnableRssSource && policy.feature("rssSource")
            newUser.book_source_limit = LicenseService.effectiveLimit(
                policy.defaultUserBookSourceLimit,
                policy.userBookSourceLimit
            )
            newUser.book_limit = LicenseService.effectiveLimit(
                policy.defaultUserBookLimit,
                policy.userBookLimit
            )
            val loginData = saveUserSession(context, newUser)
            return returnData.setData(loginData)
        }
        if (!isLogin) {
            return returnData.setErrorMsg("用户名已被占用")
        }
        val userInfo = existedUser.toDataClass<User>()
        if (userInfo == null) {
            return returnData.setErrorMsg("用户信息错误")
        }
        val passwordEncrypted = genEncryptedPassword(password, userInfo.salt)
        if (passwordEncrypted != userInfo.password) {
            return returnData.setErrorMsg("密码错误")
        }
        val loginData = saveUserSession(context, userInfo)
        return returnData.setData(loginData)
    }

    suspend fun logout(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure) {
            return returnData.setErrorMsg("不支持的操作")
        }
        val username = context.session().get<String>("username") ?: ""
        context.session().destroy()
        var accessToken = context.queryParam("accessToken").firstOrNull() ?: ""
        if (accessToken.isNotEmpty()) {
            val tmp = accessToken.split(":", limit = 2)
            if (tmp.size >= 2) {
                accessToken = tmp[1]
                var userMap: MutableMap<String, MutableMap<String, Any>> = linkedMapOf()
                userMutex.lock()
                try {
                    val userMapJson = asJsonObject(getStorage("data", "users"))
                    if (userMapJson != null) {
                        userMap = userMapJson.map as MutableMap<String, MutableMap<String, Any>>
                    }
                    val currentUser = userMap.getOrDefault(username, null)
                    if (currentUser == null) {
                        return returnData.setErrorMsg("系统错误")
                    }
                    val tokenMapVal = currentUser.getOrDefault("token_map", null)
                    val tokenMap = tokenMapVal as? MutableMap<String, Long>
                    if (tokenMap != null) {
                        tokenMap.remove(accessToken)
                        currentUser.put("token_map", tokenMap)
                    }
                    if (currentUser.getOrDefault("token", "").equals(accessToken)) {
                        currentUser.put("token", "")
                    }
                    userMap.put(username, currentUser)
                    saveStorage("data", "users", value = Json.encode(userMap))
                } finally {
                    userMutex.unlock()
                }
            }
        }
        return returnData.setErrorMsg("请重新登录").setData("NEED_LOGIN")
    }

    suspend fun getUserList(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("userManagement")) {
            return returnData.setErrorMsg("当前许可证未开启用户管理")
        }
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure || appConfig.secureKey.isEmpty()) {
            return returnData.setErrorMsg("不支持的操作")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        var userMap: MutableMap<String, MutableMap<String, Any>> = linkedMapOf()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, MutableMap<String, Any>>
        }
        var userList: ArrayList<Map<String, Any>>? = null
        userList = arrayListOf()
        userMap.forEach {
            userList.add(formatUser(it.value))
        }
        return returnData.setData(userList)
    }

    suspend fun addUser(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("userManagement")) {
            return returnData.setErrorMsg("当前许可证未开启用户管理")
        }
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure || appConfig.secureKey.isEmpty()) {
            return returnData.setErrorMsg("不支持的操作")
        }
        val username = context.bodyAsJson.getString("username") ?: ""
        val password = context.bodyAsJson.getString("password") ?: ""
        if (username.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入用户名")
        }
        if (password.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入密码")
        }
        if (username.length < 5) {
            return returnData.setErrorMsg("用户名不能低于5位")
        }
        val policy = LicenseService.policy(context.request().host())
        val minPasswordLength = LicenseService.effectiveMinPasswordLength(policy, appConfig)
        if (password.length < minPasswordLength) {
            return returnData.setErrorMsg("密码不能低于${minPasswordLength}位")
        }
        if (username.equals("default")) {
            return returnData.setErrorMsg("用户名不能为非法字符")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val usernameReg = Regex("[a-z0-9]+", RegexOption.IGNORE_CASE)
        if (!usernameReg.matches(username)) {
            return returnData.setErrorMsg("用户名只能由字母和数字组成")
        }
        var userMap: MutableMap<String, Map<String, Any>> = linkedMapOf()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
        }
        val existedUser = userMap.getOrDefault(username, null)
        if (existedUser != null) {
            return returnData.setErrorMsg("用户已存在")
        }
        val userLimit = getUserLimit(context)
        if (userMap.keys.size >= userLimit) {
            return returnData.setErrorMsg("超过用户数上限")
        }
        val enableWebdav = context.bodyAsJson.getBoolean("enableWebdav")
        val enableLocalStore = context.bodyAsJson.getBoolean("enableLocalStore")
        val enableBookSource = context.bodyAsJson.getBoolean("enableBookSource")
        val enableRssSource = context.bodyAsJson.getBoolean("enableRssSource")
        val bookSourceLimit = context.bodyAsJson.getInteger("bookSourceLimit")
        val bookLimit = context.bodyAsJson.getInteger("bookLimit")
        val salt = getRandomString(8)
        val passwordEncrypted = genEncryptedPassword(password, salt)
        val sourceLimitDecision = DefaultUserPolicy.resolveLimit(
            bookSourceLimit,
            policy.defaultUserBookSourceLimit,
            policy.userBookSourceLimit
        )
        if (sourceLimitDecision is UserLimitDecision.Rejected) {
            return returnData.setErrorMsg("书源上限不能超过许可证允许的 ${policy.userBookSourceLimit}")
        }
        val bookLimitDecision = DefaultUserPolicy.resolveLimit(
            bookLimit,
            policy.defaultUserBookLimit,
            policy.userBookLimit
        )
        if (bookLimitDecision is UserLimitDecision.Rejected) {
            return returnData.setErrorMsg("书籍上限不能超过许可证允许的 ${policy.userBookLimit}")
        }
        val newUser = User(username, passwordEncrypted, salt)
        newUser.enable_webdav = (enableWebdav ?: policy.defaultUserEnableWebdav) && policy.feature("webdav")
        newUser.enable_local_store = (enableLocalStore ?: policy.defaultUserEnableLocalStore) && policy.feature("localStore")
        newUser.enable_book_source = (enableBookSource ?: policy.defaultUserEnableBookSource) && policy.feature("bookSource")
        newUser.enable_rss_source = (enableRssSource ?: policy.defaultUserEnableRssSource) && policy.feature("rssSource")
        newUser.book_source_limit = (sourceLimitDecision as UserLimitDecision.Allowed).limit
        newUser.book_limit = (bookLimitDecision as UserLimitDecision.Allowed).limit
        userMap.put(newUser.username, newUser.toMap())
        saveStorage("data", "users", value = Json.encode(userMap))
        var userList: ArrayList<Map<String, Any>>? = null
        userList = arrayListOf()
        userMap.forEach {
            userList.add(formatUser(it.value))
        }
        return returnData.setData(userList)
    }

    suspend fun resetPassword(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("userManagement")) {
            return returnData.setErrorMsg("当前许可证未开启用户管理")
        }
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure || appConfig.secureKey.isEmpty()) {
            return returnData.setErrorMsg("不支持的操作")
        }
        val username = context.bodyAsJson.getString("username") ?: ""
        val password = context.bodyAsJson.getString("password") ?: ""
        if (username.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入用户名")
        }
        if (password.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入密码")
        }
        val policy = LicenseService.policy(context.request().host())
        val minPasswordLength = LicenseService.effectiveMinPasswordLength(policy, appConfig)
        if (password.length < minPasswordLength) {
            return returnData.setErrorMsg("密码不能低于${minPasswordLength}位")
        }
        if (username.equals("default")) {
            return returnData.setErrorMsg("用户不存在")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        var userMap: MutableMap<String, MutableMap<String, Any>> = linkedMapOf()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, MutableMap<String, Any>>
        }
        val existedUser = userMap.getOrDefault(username, null)
        if (existedUser == null) {
            return returnData.setErrorMsg("用户不存在")
        }
        val salt = getRandomString(8)
        val passwordEncrypted = genEncryptedPassword(password, salt)
        existedUser.put("salt", salt)
        existedUser.put("password", passwordEncrypted)
        existedUser.put("token", "")
        existedUser.put("token_map", linkedMapOf<String, Long>())
        userMap.put(username, existedUser)
        saveStorage("data", "users", value = Json.encode(userMap as MutableMap<String, Map<String, Any>>))
        return returnData.setData("")
    }

    suspend fun deleteUsers(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("userManagement")) {
            return returnData.setErrorMsg("当前许可证未开启用户管理")
        }
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure || appConfig.secureKey.isEmpty()) {
            return returnData.setErrorMsg("不支持的操作")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val userJsonArray = context.bodyAsJsonArray
        val requestedUsernames = (0 until userJsonArray.size()).mapNotNull { userJsonArray.getString(it) }
        val currentUsername = context.session().get<String>("username") ?: ""
        UserSessionSafetyPolicy.deletionError(requestedUsernames, currentUsername)?.let {
            return returnData.setErrorMsg(it)
        }
        var userMap: MutableMap<String, MutableMap<String, Any>> = linkedMapOf()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            for (i in 0 until userJsonArray.size()) {
                val username = userJsonArray.getString(i)
                if (username != null && userMapJson.containsKey(username)) {
                    userMapJson.remove(username)
                    val userHome = File(getWorkDir("storage", "data", username))
                    logger.info("delete userHome: {}", userHome)
                    if (userHome.exists()) {
                        userHome.deleteRecursively()
                    }
                }
            }
            userMap = userMapJson.map as MutableMap<String, MutableMap<String, Any>>
            saveStorage("data", "users", value = Json.encode(userMap))
        }
        var userList: ArrayList<Map<String, Any>>? = null
        userList = arrayListOf()
        userMap.forEach {
            userList.add(formatUser(it.value))
        }
        return returnData.setData(userList)
    }

    suspend fun clearInactiveUsers(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("userManagement")) {
            return returnData.setErrorMsg("当前许可证未开启用户管理")
        }
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure || appConfig.secureKey.isEmpty()) {
            return returnData.setErrorMsg("不支持的操作")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val inactiveDay = context.bodyAsJson.getInteger("inactiveDay", 0)
        InactiveUserCleanupPolicy.validationError(inactiveDay)?.let {
            return returnData.setErrorMsg(it)
        }
        clearInactiveUsers(inactiveDay, context.session().get<String>("username") ?: "")
        return getUserList(context)
    }

    suspend fun clearInactiveUsers(day: Int, currentUsername: String = "") {
        InactiveUserCleanupPolicy.validationError(day)?.let {
            logger.warn("忽略非法不活跃用户清理天数：{}", day)
            return
        }
        val expireTime = InactiveUserCleanupPolicy.cutoffMillis(System.currentTimeMillis(), day)
        forEachUser { user ->
            if (UserSessionSafetyPolicy.isDeletionProtected(user.username, currentUsername)) {
                false
            } else if (user.last_login_at < expireTime) {
                logger.info("delete user: {}", user)
                val userHome = File(getWorkDir("storage", "data", user.username))
                logger.info("delete userHome: {}", userHome)
                if (userHome.exists()) {
                    userHome.deleteRecursively()
                }
                true
            } else {
                false
            }
        }
    }

    suspend fun updateUser(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!LicenseService.policy(context.request().host()).feature("userManagement")) {
            return returnData.setErrorMsg("当前许可证未开启用户管理")
        }
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!appConfig.secure || appConfig.secureKey.isEmpty()) {
            return returnData.setErrorMsg("不支持的操作")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val username = context.bodyAsJson.getString("username") ?: ""
        if (username.isEmpty()) {
            return returnData.setErrorMsg("参数错误")
        }
        val enableWebdav = context.bodyAsJson.getBoolean("enableWebdav")
        val enableLocalStore = context.bodyAsJson.getBoolean("enableLocalStore")
        val enableBookSource = context.bodyAsJson.getBoolean("enableBookSource")
        val enableRssSource = context.bodyAsJson.getBoolean("enableRssSource")
        val bookSourceLimit = context.bodyAsJson.getInteger("bookSourceLimit")
        val bookLimit = context.bodyAsJson.getInteger("bookLimit")
        var userMap: MutableMap<String, MutableMap<String, Any>> = linkedMapOf()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, MutableMap<String, Any>>
            val existedUser = userMap.getOrDefault(username, null)
            if (existedUser == null) {
                return returnData.setErrorMsg("用户不存在")
            }
            val policy = LicenseService.policy(context.request().host())
            if (enableWebdav != null) {
                existedUser.put("enable_webdav", enableWebdav && policy.feature("webdav"))
            }
            if (enableLocalStore != null) {
                existedUser.put("enable_local_store", enableLocalStore && policy.feature("localStore"))
            }
            if (enableBookSource != null) {
                existedUser.put("enable_book_source", enableBookSource && policy.feature("bookSource"))
            }
            if (enableRssSource != null) {
                existedUser.put("enable_rss_source", enableRssSource && policy.feature("rssSource"))
            }
            if (bookSourceLimit != null) {
                if (policy.userBookSourceLimit > 0 && bookSourceLimit > policy.userBookSourceLimit) {
                    return returnData.setErrorMsg("书源上限不能超过许可证允许的 ${policy.userBookSourceLimit}")
                }
                existedUser.put("book_source_limit", LicenseService.effectiveLimit(bookSourceLimit, policy.userBookSourceLimit))
            }
            if (bookLimit != null) {
                if (policy.userBookLimit > 0 && bookLimit > policy.userBookLimit) {
                    return returnData.setErrorMsg("书籍上限不能超过许可证允许的 ${policy.userBookLimit}")
                }
                existedUser.put("book_limit", LicenseService.effectiveLimit(bookLimit, policy.userBookLimit))
            }
            userMap.put(username, existedUser)
            saveStorage("data", "users", value = Json.encode(userMap))
        }
        var userList: ArrayList<Map<String, Any>>? = null
        userList = arrayListOf()
        userMap.forEach {
            userList.add(formatUser(it.value))
        }
        return returnData.setData(userList)
    }

    suspend fun getUserInfo(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        checkAuth(context)
        val username = context.session().get<String>("username")
        val secure = env.getProperty("reader.app.secure", Boolean::class.java)
        val secureKey = env.getProperty("reader.app.secureKey")
        var userInfo: Any? = null
        if (username != null) {
            val user = getUserInfoClass(username)
            if (user != null) {
                userInfo = formatUser(user)
            }
        }
        val fontsDir = getWorkDir("storage", "assets", "fonts")
        var fontsList: ArrayList<Map<String, Any>>? = null
        fontsList = arrayListOf()
        File(fontsDir).listFilesRecursively().forEach {
            if (!it.name.startsWith(".") && it.isFile()) {
                val fileName = it.name
                val ext = getFileExt(fileName)
                if (ext == "ttf") {
                    fontsList.add(mapOf("name" to it.name, "size" to it.length()))
                }
            }
        }
        return returnData.setData(
            mapOf(
                "userInfo" to userInfo,
                "secure" to secure,
                "secureKey" to secureKey?.isNotEmpty(),
                "fonts" to fontsList
            )
        )
    }

    suspend fun saveUserConfig(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val content = context.bodyAsJson
        if (content == null) {
            return returnData.setErrorMsg("参数错误")
        }
        content.put("@updateTime", System.currentTimeMillis())
        val userNameSpace = getUserNameSpace(context)
        saveUserStorage(userNameSpace, "userConfig", content)
        return returnData.setData("")
    }

    suspend fun getUserConfig(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val userNameSpace = getUserNameSpace(context)
        val userConfig = asJsonObject(getUserStorage(userNameSpace, "userConfig"))
        if (userConfig == null) {
            return returnData.setErrorMsg("没有备份文件")
        }
        return returnData.setData(userConfig.map)
    }

    suspend fun uploadFile(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = LicenseService.policy(context.request().host())
        if (!policy.feature("fileManager")) {
            return returnData.setErrorMsg("当前许可证未开启文件管理")
        }
        if (context.fileUploads() == null || context.fileUploads().isEmpty()) {
            return returnData.setErrorMsg("请上传文件")
        }
        val totalBytes = context.fileUploads().sumOf { File(it.uploadedFileName()).length() }
        if (LicenseService.uploadLimitExceeded(policy, totalBytes)) {
            return returnData.setErrorMsg("上传文件超过许可证允许的 ${policy.maxUploadSizeMb} MB")
        }
        val userNameSpace = getUserNameSpace(context)
        val assetsRoot = File(getWorkDir("storage", "assets", userNameSpace))
        val rawType = context.request().getParam("type")
        val targets = context.fileUploads().mapNotNull { upload ->
            val uploadedFile = File(upload.uploadedFileName())
            if (!uploadedFile.exists()) return@mapNotNull null
            val target = UploadPathPolicy.resolve(assetsRoot, rawType, upload.fileName())
                ?: return returnData.setErrorMsg("文件路径不合法")
            Triple(uploadedFile, upload.fileName(), target)
        }
        return StorageQuotaPolicy.withUserLock(userNameSpace) {
            if (
                StorageQuotaPolicy.exceedsUserStorage(
                    policy,
                    File(getWorkDir("storage")),
                    userNameSpace,
                    totalBytes,
                    targets.map { it.third.file }
                )
            ) {
                return@withUserLock returnData.setErrorMsg(
                    "存储空间超过许可证允许的 ${policy.maxStorageMb} MB"
                )
            }
            val fileList = JsonArray()
            targets.forEach { (uploadedFile, originalFileName, target) ->
                logger.info("uploadFile: {} {} {}", uploadedFile, originalFileName, target.file)
                val newFile = target.file
                if (!newFile.parentFile.exists() &&
                    !newFile.parentFile.mkdirs() &&
                    !newFile.parentFile.exists()
                ) {
                    uploadedFile.deleteRecursively()
                    return@withUserLock returnData.setErrorMsg("创建目录失败")
                }
                if (newFile.exists()) {
                    newFile.delete()
                }
                logger.info("moveTo: {}", newFile)
                if (uploadedFile.copyRecursively(newFile)) {
                    fileList.add("/assets/$userNameSpace/${target.category}/${target.fileName}")
                }
                uploadedFile.deleteRecursively()
            }
            returnData.setData(fileList.getList())
        }
    }

    suspend fun deleteFile(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!LicenseService.policy(context.request().host()).feature("fileManager")) {
            return returnData.setErrorMsg("当前许可证未开启文件管理")
        }
        var url: String? = null
        if (context.request().method() == HttpMethod.POST) {
            url = context.bodyAsJson.getString("url") ?: ""
        } else {
            url = context.queryParam("url").firstOrNull() ?: ""
        }
        if (url.isNullOrEmpty()) {
            return returnData.setErrorMsg("请输入文件链接")
        }
        val userNameSpace = getUserNameSpace(context)
        val assetsPrefix = "/assets/" + userNameSpace + "/"
        if (!url.startsWith(assetsPrefix)) {
            return returnData.setErrorMsg("文件链接错误")
        }
        /*
         * 光有前缀检查不够：`/assets/我/../别人/文件` 前缀成立，但 `..` 会跑出
         * 自己的目录。实测用它删掉过别的用户命名空间下的文件。
         * 这里把 `..` 解析掉之后必须仍然落在自己的 assets 目录内。
         */
        val assetsRoot = File(getWorkDir("storage", "assets", userNameSpace))
        val file = resolveUnder(assetsRoot, url.removePrefix(assetsPrefix))
            ?: return returnData.setErrorMsg("文件链接错误")
        logger.info("delete file: {}", file)
        file.deleteRecursively()
        return returnData.setData("")
    }

    suspend fun downloadBackupFile(context: RoutingContext) {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            context.success(returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"))
            return
        }
        if (!LicenseService.policy(context.request().host()).feature("localBackup")) {
            context.success(returnData.setErrorMsg("当前许可证未开启本地备份下载"))
            return
        }
        val bookController = BookController(coroutineContext)
        val userNameSpace = getUserNameSpace(context)
        val latestZipFilePath = bookController.getLastBackFileFromWebdav(userNameSpace)
        val backupDir = getWorkDir("storage", "data", userNameSpace, "backup")
        val backupFile = bookController.createUserBackup(userNameSpace, backupDir, latestZipFilePath)
        if (backupFile == null) {
            context.success(returnData.setErrorMsg("备份失败"))
            return
        }
        val response = context.response().putHeader("Cache-Control", "86400")
        response.putHeader(
            "Content-Disposition",
            "attachment; filename=" + URLEncoder.encode(backupFile.name, "UTF-8")
        )
        response.sendFile(backupFile.toString())
    }

    suspend fun forEachUser(handler: suspend CoroutineScope.(user: User) -> Boolean) {
        if (appConfig.secure) {
            var userMap: MutableMap<String, Map<String, Any>> = linkedMapOf()
            val userMapJson = asJsonObject(getStorage("data", "users"))
            if (userMapJson != null) {
                userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
            }
            var hasChanged = false
            with(userMap.entries.iterator()) {
                forEach {
                    val user = it.value
                    if (user != null) {
                        val username = user.getOrDefault("username", "") as String? ?: ""
                        if (!username.isNullOrEmpty()) {
                            val existedUser = userMap.getOrDefault(username, null)?.toDataClass<User>()
                            if (existedUser != null) {
                                if (handler(existedUser)) {
                                    hasChanged = true
                                    remove()
                                }
                            }
                        }
                    }
                }
            }
            if (hasChanged) {
                saveStorage("data", "users", value = Json.encode(userMap))
            }
        }
    }
}
