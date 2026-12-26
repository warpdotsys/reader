package com.htmake.reader.api.controller

import com.htmake.reader.api.ReturnData
import com.htmake.reader.api.SourceSubscriptionPolicy
import com.htmake.reader.entity.User
import com.htmake.reader.license.LicensePayload
import com.htmake.reader.license.LicenseService
import com.htmake.reader.utils.toIntOr
import com.htmake.reader.utils.SpringContextUtils
import com.htmake.reader.utils.asJsonArray
import com.htmake.reader.utils.asJsonObject
import com.htmake.reader.utils.deleteRecursively
import com.htmake.reader.utils.getStorageFile
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.parseJsonStringList
import com.htmake.reader.utils.success
import io.legado.app.data.entities.BookSource
import io.vertx.core.buffer.Buffer
import io.vertx.core.http.HttpMethod
import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import io.vertx.ext.web.client.HttpResponse
import io.vertx.ext.web.client.WebClient
import io.vertx.kotlin.coroutines.awaitResult
import kotlinx.coroutines.CancellationException
import mu.KLogger
import mu.KotlinLogging
import java.io.File
import kotlin.coroutines.CoroutineContext

private val logger: KLogger = KotlinLogging.logger { }

class BookSourceController(coroutineContext: CoroutineContext) : BaseController(coroutineContext) {

    private var webClient: WebClient =
        SpringContextUtils.getBean("webClient", WebClient::class.java)

    fun getUserBookSourceJsonOpt(
        userNameSpace: String,
        fields: Set<String>? = null,
        checkNotEmpty: Set<String>? = null,
        booleanFields: Set<String>? = null
    ): JsonArray? {
        val bookSourceFile = resolveBookSourceFile(userNameSpace)
            ?: return null
        val bookSourceList = parseJsonStringList(
            bookSourceFile,
            fields,
            checkNotEmpty = checkNotEmpty,
            booleanFields = booleanFields
        )
        return bookSourceList
    }

    fun getUserBookSourceJson(userNameSpace: String): JsonArray? {
        var bookSourceList = asJsonArray(getUserStorage(userNameSpace, "bookSource"))
        /*
         * 空数组也要回退到共享表。
         *
         * 原来只判 `== null`。后果是一个**真实存在的数据灾难**：
         *
         *   用户自己没有书源表 → 看到的是 default 的 2885 条
         *   他在「书源管理」里**加一个**源 → saveBookSource 从空数组开始写
         *     → 用户表变成 1 条 → resolveBookSourceFile 认为用户表合法
         *     → 界面上的书源从 2885 条变成 1 条，其余全部「消失」
         *
         * 实测复现：保存一个 bookSourceUrl=https://no.invalid/s 的源之后，
         * getBookSources?simple=1 从 2885 掉到 1，只能从备份恢复文件。
         *
         * 对用户来说「没有自己的表」和「表是空的」是同一个意思，
         * 应该走同一条路：都用共享表。
         */
        if ((bookSourceList == null || !isBookSourceListValid(bookSourceList)) && !userNameSpace.equals("default")) {
            val systemBookSourceList = asJsonArray(getUserStorage("default", "bookSource"))
            if (systemBookSourceList != null && isBookSourceListValid(systemBookSourceList)) {
                bookSourceList = systemBookSourceList
            }
        }
        return bookSourceList
    }

    private fun isBookSourceListValid(bookSourceList: JsonArray?): Boolean {
        if (bookSourceList == null || bookSourceList.isEmpty) return false
        return try {
            val first = bookSourceList.getJsonObject(0) ?: return false
            !first.getString("bookSourceUrl").isNullOrBlank()
        } catch (e: Exception) {
            false
        }
    }

    suspend fun canEditBookSource(context: RoutingContext): Boolean {
        if (!LicenseService.policy(context.request().host()).feature("bookSource")) {
            return false
        }
        if (!appConfig.secure) {
            return true
        }
        val userInfo = context.get<User>("userInfo")
        if (userInfo == null) {
            return false
        }
        return userInfo.enable_book_source
    }

    suspend fun saveBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditBookSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val bookSource = BookSource.fromJson(context.bodyAsString).getOrNull()
        if (bookSource == null) {
            return returnData.setErrorMsg("参数错误")
        }
        /* bookSourceUrl 不能为空 —— 否则会写进一条没有任何 URL 的书源，让整张用户书源表失效。实测书源列表会从 2885 掉到 1。 */
        if (bookSource.bookSourceUrl.isBlank()) {
            return returnData.setErrorMsg("书源链接不能为空")
        }
        val userNameSpace = getUserNameSpace(context)
        var bookSourceList = getUserBookSourceJson(userNameSpace) ?: JsonArray()
        val urlMap = LinkedHashMap<String, Int>()
        for (i in 0 until bookSourceList.size()) {
            val bookSourceUrl =
                bookSourceList.getJsonObject(i).getString("bookSourceUrl")
            urlMap[bookSourceUrl] = i
        }
        val existIndex = urlMap.getOrDefault(bookSource.bookSourceUrl, -1)
        if (existIndex >= 0) {
            val sourceList = bookSourceList.list
            sourceList[existIndex] = JsonObject.mapFrom(bookSource)
            bookSourceList = JsonArray(sourceList)
        } else {
            val userInfo = context.get<User>("userInfo")
            val policy = LicenseService.policy(context.request().host())
            val sourceLimit = LicenseService.effectiveLimit(userInfo?.book_source_limit ?: 0, policy.userBookSourceLimit)
            if (sourceLimit > 0 && bookSourceList.size() >= sourceLimit) {
                return returnData.setErrorMsg("你已达到书源数上限 $sourceLimit，请联系管理员")
            }
            bookSourceList.add(JsonObject.mapFrom(bookSource))
        }
        saveUserStorage(userNameSpace, "bookSource", bookSourceList)
        generateBookSourceMap(userNameSpace, bookSourceList)
        return returnData.setData("")
    }

    suspend fun saveBookSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditBookSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val bookSourceJsonArray = context.bodyAsJsonArray
        if (bookSourceJsonArray == null) {
            return returnData.setErrorMsg("参数错误")
        }
        return saveBookSources(context, bookSourceJsonArray)
    }

    fun saveBookSources(context: RoutingContext, bookSourceJsonArray: JsonArray): ReturnData {
        return saveUserBookSources(
            getUserNameSpace(context),
            context.get<User>("userInfo"),
            bookSourceJsonArray,
            LicenseService.policy(context.request().host())
        )
    }

    fun saveUserBookSources(
        userNameSpace: String,
        userInfo: User?,
        bookSourceJsonArray: JsonArray,
        policy: LicensePayload = LicenseService.policy()
    ): ReturnData {
        val returnData = ReturnData()
        var bookSourceList = getUserBookSourceJson(userNameSpace)
        if (bookSourceList == null) {
            bookSourceList = JsonArray()
        }
        val urlMap = LinkedHashMap<String, Int>()
        for (i in 0 until bookSourceList.size()) {
            val bookSourceUrl =
                bookSourceList.getJsonObject(i).getString("bookSourceUrl")
            urlMap[bookSourceUrl] = i
        }
        if (!policy.feature("bookSource")) {
            return returnData.setErrorMsg("当前许可证未开启书源功能")
        }
        val sourceLimit = LicenseService.effectiveLimit(userInfo?.book_source_limit ?: 0, policy.userBookSourceLimit)
        var isOverLimit = false
        var addCnt = 0
        val maxIndex = bookSourceList.size() - 1
        val updateIndex = LinkedHashSet<Int>()
        for (k in 0 until bookSourceJsonArray.size()) {
            val bookSource = try {
                BookSource.fromJson(bookSourceJsonArray.getJsonObject(k).toString()).getOrNull()
            } catch (e: Exception) {
                null
            }
            if (bookSource == null) continue
            val existIndex = urlMap.getOrDefault(bookSource.bookSourceUrl, -1)
            if (existIndex >= 0) {
                bookSourceList.set(existIndex, JsonObject.mapFrom(bookSource))
                if (existIndex > maxIndex) continue
                updateIndex.add(existIndex)
                continue
            }
            if (sourceLimit > 0 && bookSourceList.size() >= sourceLimit) {
                isOverLimit = true
                break
            }
            addCnt++
            bookSourceList.add(JsonObject.mapFrom(bookSource))
            urlMap[bookSource.bookSourceUrl] = bookSourceList.size() - 1
        }
        saveUserStorage(userNameSpace, "bookSource", bookSourceList)
        generateBookSourceMap(userNameSpace, bookSourceList)
        val tip = "新增${addCnt}条书源，更新${updateIndex.size}条书源"
        if (isOverLimit) {
            return returnData.setErrorMsg(tip + "。你已达到书源数上限，请联系管理员")
        }
        return returnData.setData("", tip)
    }

    suspend fun getBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!LicenseService.policy(context.request().host()).feature("bookSource")) {
            return returnData.setErrorMsg("当前许可证未开启书源功能")
        }
        var bookSourceUrl: String
        if (context.request().method() == HttpMethod.POST) {
            bookSourceUrl = context.bodyAsJson.getString("bookSourceUrl") ?: ""
        } else {
            bookSourceUrl = context.queryParam("bookSourceUrl").firstOrNull() ?: ""
        }
        if (bookSourceUrl.isNullOrEmpty()) {
            return returnData.setErrorMsg("书源链接不能为空")
        }
        val userNameSpace = getUserNameSpace(context)
        val urlMap = getBookSourceMap(userNameSpace)
        val existIndex = urlMap.getOrDefault(bookSourceUrl, -1)
        if (existIndex < 0) {
            return returnData.setErrorMsg("书源信息不存在")
        }
        val bookSourceFile = resolveBookSourceFile(userNameSpace)
            ?: return returnData.setErrorMsg("没有可用的书源")
        val bookSourceList = parseJsonStringList(
            bookSourceFile,
            startIndex = existIndex,
            endIndex = existIndex
        ) ?: return returnData.setErrorMsg("书源信息不存在")
        return returnData.setData(JsonObject(bookSourceList.getString(0)).map)
    }

    suspend fun getBookSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!LicenseService.policy(context.request().host()).feature("bookSource")) {
            return returnData.setErrorMsg("当前许可证未开启书源功能")
        }
        var simple = 0
        if (context.request().method() == HttpMethod.POST) {
            simple = context.bodyAsJson.getInteger("simple", 0)
        } else {
            simple = context.queryParam("simple").firstOrNull().toIntOr(0)
        }
        val userNameSpace = getUserNameSpace(context)
        val bookSourceList = getUserBookSourceJsonOpt(
            userNameSpace,
            if (simple > 0) setOf(
                "bookSourceGroup", "bookSourceName", "bookSourceUrl",
                "customButton", "eventListener"
            ) else null,
            if (simple > 0) setOf("exploreUrl") else null,
            if (simple > 0) setOf("enabled", "customButton", "eventListener") else null
        )
        if (bookSourceList != null) {
            return returnData.setData(bookSourceList.list.map { JsonObject(it as String).map })
        }
        return returnData.setData(arrayListOf<Any>())
    }

    suspend fun deleteBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditBookSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val bookSource = BookSource.fromJson(context.bodyAsString).getOrNull()
        if (bookSource == null) {
            return returnData.setErrorMsg("参数错误")
        }
        /* bookSourceUrl 不能为空 —— 否则会写进一条没有任何 URL 的书源，让整张用户书源表失效。实测书源列表会从 2885 掉到 1。 */
        if (bookSource.bookSourceUrl.isBlank()) {
            return returnData.setErrorMsg("书源链接不能为空")
        }
        val userNameSpace = getUserNameSpace(context)
        var bookSourceList = getUserBookSourceJson(userNameSpace)
        if (bookSourceList == null) {
            bookSourceList = JsonArray()
        }
        val urlMap = getBookSourceMap(userNameSpace)
        val existIndex = urlMap.getOrDefault(bookSource.bookSourceUrl, -1)
        if (existIndex >= 0) {
            bookSourceList.remove(existIndex)
        }
        saveUserStorage(userNameSpace, "bookSource", bookSourceList)
        generateBookSourceMap(userNameSpace, bookSourceList)
        return returnData.setData("")
    }

    suspend fun deleteBookSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditBookSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val bookSourceJsonArray = context.bodyAsJsonArray
        val userNameSpace = getUserNameSpace(context)
        var bookSourceList = getUserBookSourceJson(userNameSpace)
        if (bookSourceList == null) {
            bookSourceList = JsonArray()
        }
        for (k in 0 until bookSourceJsonArray.size()) {
            val bookSourceUrl = bookSourceJsonArray.getJsonObject(k).getString("bookSourceUrl")
            if (bookSourceUrl.isNullOrEmpty()) continue
            var existIndex = -1
            for (i in 0 until bookSourceList.size()) {
                val _bookSourceUrl = bookSourceList.getJsonObject(i).getString("bookSourceUrl")
                if (bookSourceUrl.equals(_bookSourceUrl)) {
                    existIndex = i
                    break
                }
            }
            if (existIndex < 0) continue
            bookSourceList.remove(existIndex)
        }
        saveUserStorage(userNameSpace, "bookSource", bookSourceList)
        generateBookSourceMap(userNameSpace, bookSourceList)
        return returnData.setData("")
    }

    suspend fun deleteAllBookSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!canEditBookSource(context)) {
            return returnData.setErrorMsg("权限不足")
        }
        val userNameSpace = getUserNameSpace(context)
        saveUserStorage(userNameSpace, "bookSource", JsonArray())
        generateBookSourceMap(userNameSpace, JsonArray())
        return returnData.setData("")
    }

    suspend fun setAsDefaultBookSources(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val username = context.bodyAsJson.getString("username") ?: ""
        if (!SafePathSegment.isValid(username)) {
            return returnData.setErrorMsg("用户名不合法")
        }
        val bookSourceList = asJsonArray(getUserStorage(username, "bookSource"))
            ?: return returnData.setErrorMsg("用户书源不存在")
        saveUserStorage("default", "bookSource", bookSourceList.list)
        generateBookSourceMap("default", bookSourceList)
        return returnData.setData("设置默认书源成功")
    }

    suspend fun readSourceFile(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val policy = LicenseService.policy(context.request().host())
        if (!policy.feature("bookSource") || !policy.feature("localImport")) {
            return returnData.setErrorMsg("当前许可证未开启书源文件导入")
        }
        if (context.fileUploads() == null || context.fileUploads().isEmpty()) {
            return returnData.setErrorMsg("请上传文件")
        }
        var sourceList: JsonArray? = null
        sourceList = JsonArray()
        context.fileUploads().forEach {
            val file = File(it.uploadedFileName())
            if (file.exists()) {
                sourceList.add(file.readText())
                file.delete()
            }
        }
        return returnData.setData(sourceList.getList())
    }

    suspend fun saveFromRemoteSource(context: RoutingContext) {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            context.success(returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用"))
            return
        }
        if (!SourceSubscriptionPolicy.manualImportEnabled(LicenseService.policy(context.request().host()))) {
            context.success(returnData.setErrorMsg("当前许可证未开启远程书源订阅"))
            return
        }
        var url = ""
        if (context.request().method() == HttpMethod.POST) {
            url = context.bodyAsJson.getString("url") ?: ""
        } else {
            url = context.queryParam("url").firstOrNull() ?: ""
        }
        if (url.isEmpty()) {
            context.success(returnData.setErrorMsg("请输入远程书源链接"))
            return
        }
        val body = fetchRemoteBookSources(url)
        if (body == null) {
            context.success(returnData.setErrorMsg("远程书源链接错误"))
            return
        }
        val result = try {
            saveBookSources(context, body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("保存远程书源失败: {}", e.message ?: e.javaClass.simpleName)
            returnData.setErrorMsg("远程书源内容格式错误")
        }
        context.success(result)
    }

    suspend fun updateRemoteSourceSub(userNameSpace: String, user: User?) {
        var remoteBookSourceList =
            asJsonArray(getUserStorage(userNameSpace, "remoteBookSourceSub")) ?: return
        for (i in 0 until remoteBookSourceList.size()) {
            var remoteBookSource = remoteBookSourceList.getJsonObject(i)
            var url = remoteBookSource.getString("link")
            if (url.isNullOrEmpty()) continue
            val body = fetchRemoteBookSources(url)
            if (body == null) {
                logger.warn("跳过无效远程书源订阅更新: url={}", url)
                continue
            }
            try {
                logger.info(
                    "updateRemoteSourceSub link={}, result={}",
                    url,
                    saveUserBookSources(userNameSpace, user, body).errorMsg
                )
                saveUserStorage(
                    userNameSpace,
                    "remoteBookSourceSub",
                    remoteBookSourceList.set(
                        i,
                        remoteBookSource.put("lastSyncTime", System.currentTimeMillis())
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "更新远程书源失败: url=$url" }
            }
        }
        generateBookSourceMap(userNameSpace)
    }

    private suspend fun fetchRemoteBookSources(url: String): JsonArray? {
        val normalizedUrl = url.trim()
        if (!normalizedUrl.startsWith("http://", ignoreCase = true) &&
            !normalizedUrl.startsWith("https://", ignoreCase = true)
        ) {
            logger.warn("远程书源链接协议无效: url={}", normalizedUrl)
            return null
        }
        return try {
            val response = awaitResult<HttpResponse<Buffer>> { handler ->
                webClient.getAbs(normalizedUrl).timeout(3000L).send(handler)
            }
            if (response.statusCode() !in 200..299) {
                logger.warn(
                    "远程书源下载返回异常状态: url={}, status={}",
                    normalizedUrl,
                    response.statusCode()
                )
                return null
            }
            val rawBody = response.bodyAsString()?.trim().orEmpty()
            if (rawBody.isEmpty()) {
                logger.warn("远程书源响应为空: url={}", normalizedUrl)
                return null
            }
            JsonArray(rawBody)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(
                "远程书源获取或解析失败: url={}, reason={}",
                normalizedUrl,
                e.message ?: e.javaClass.simpleName
            )
            null
        }
    }

    suspend fun deleteUserBookSource(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        if (!checkManagerAuth(context)) {
            return returnData.setData("NEED_SECURE_KEY").setErrorMsg("请输入管理密码")
        }
        val userJsonArray = context.bodyAsJsonArray
        val dataRoot = File(getWorkDir("storage", "data"))
        for (i in 0 until userJsonArray.size()) {
            val username = userJsonArray.getString(i)
            if (!SafePathSegment.isValid(username)) continue
            val userDir = resolveUnder(dataRoot, username, allowRoot = false) ?: continue
            val userBookSourceFile =
                resolveUnder(userDir, "bookSource.json", allowRoot = false) ?: continue
            if (userBookSourceFile.isFile) {
                userBookSourceFile.delete()
            }
        }
        return returnData.setData("删除书源成功")
    }

    suspend fun deleteBookSourcesFile(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        if (!checkAuth(context)) {
            return returnData.setData("NEED_LOGIN").setErrorMsg("请登录后使用")
        }
        val userNameSpace = getUserNameSpace(context)
        val userBookSourceFile =
            File(getWorkDir("storage", "data", userNameSpace, "bookSource.json"))
        if (userBookSourceFile.exists()) {
            userBookSourceFile.deleteRecursively()
        }
        return returnData.setData("")
    }

    fun generateBookSourceMap(
        userNameSpace: String,
        bookSourceList: JsonArray? = null
    ): Map<String, Int> {
        val bookSourceJsonArray = bookSourceList ?: getUserBookSourceJson(userNameSpace) ?: JsonArray()
        val urlMap = LinkedHashMap<String, Int>()
        val exploreList = arrayListOf<Map<String, String?>>()
        for (i in 0 until bookSourceJsonArray.size()) {
            urlMap.put(bookSourceJsonArray.getJsonObject(i).getString("bookSourceUrl"), i)
            val exploreUrl = bookSourceJsonArray.getJsonObject(i).getString("exploreUrl")
            if (exploreUrl.isNullOrEmpty()) continue
            exploreList.add(
                mutableMapOf(
                    "bookSourceUrl" to
                        bookSourceJsonArray.getJsonObject(i).getString("bookSourceUrl"),
                    "bookSourceGroup" to
                        bookSourceJsonArray.getJsonObject(i).getString("bookSourceGroup"),
                    "bookSourceName" to
                        bookSourceJsonArray.getJsonObject(i).getString("bookSourceName")
                )
            )
        }
        saveUserStorage(userNameSpace, "bookSourceMap", urlMap)
        saveUserStorage(userNameSpace, "bookSourceExploreList", exploreList)
        return urlMap
    }

    fun getBookSourceMap(userNameSpace: String): Map<String, Int> {
        /*
         * 这里的判据必须和读文件的地方一致，否则「map 里的索引」和
         * 「文件里的条目」对不上。
         *
         * 实测：用户目录下的 bookSource.json 只有 1 条（内容还是一本书的候选源，
         * 不是书源表），而缓存下来的 bookSourceMap 有 429 条。搜索按 map 的
         * 尺寸遍历、却按索引去那个 1 条的文件里取 —— 取到第 7 个就空了，
         * 全源搜索 0.1 秒返回 0 本。
         *
         * 统一走 resolveBookSourceFile：只认「内容确实是书源表」的文件。
         */
        val sourceFile = resolveBookSourceFile(userNameSpace)
        val ns = if (sourceFile != null && sourceFile == getStorageFile("data", userNameSpace, "bookSource")) {
            userNameSpace
        } else {
            "default"
        }
        val content = getUserStorage(ns, "bookSourceMap")
        if (!content.isNullOrEmpty()) {
            return asJsonObject(content)?.map as MutableMap<String, Int>
        }
        return generateBookSourceMap(ns)
    }
}
