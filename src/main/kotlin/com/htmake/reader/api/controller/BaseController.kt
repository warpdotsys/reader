package com.htmake.reader.api.controller

import com.google.gson.reflect.TypeToken
import com.htmake.reader.config.AppConfig
import com.htmake.reader.license.LicenseService
import com.htmake.reader.license.ManagerAuthPolicy
import com.htmake.reader.entity.User
import com.htmake.reader.utils.SpringContextUtils
import com.htmake.reader.utils.asJsonObject
import com.htmake.reader.utils.genEncryptedPassword
import com.htmake.reader.utils.getStorage
import com.htmake.reader.utils.getStorageFile
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.saveStorage
import com.htmake.reader.utils.toDataClass
import com.htmake.reader.utils.toMap
import io.legado.app.utils.FileUtils
import io.vertx.core.json.Json
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicInteger
import mu.KLogger
import mu.KotlinLogging
import org.springframework.core.env.Environment
import java.io.File
import kotlin.coroutines.CoroutineContext

private val logger: KLogger = KotlinLogging.logger { }

internal class ContiguousIndexWatermark(startIndex: Int) {
    private val pending = HashSet<Int>()
    private var watermark = startIndex

    @Synchronized
    fun markCompleted(index: Int) {
        if (index <= watermark) return
        pending.add(index)
        while (pending.remove(watermark + 1)) {
            watermark++
        }
    }

    @Synchronized
    fun value(): Int = watermark
}

open class BaseController(override val coroutineContext: CoroutineContext) : CoroutineScope {

    private var loginExpireDays: Int = 7

    val appConfig: AppConfig = SpringContextUtils.getBean("appConfig", AppConfig::class.java)

    val env: Environment = SpringContextUtils.getBean(Environment::class.java)

    val userMutex: Mutex = Mutex()

    suspend fun saveUserSession(
        context: RoutingContext,
        user: User,
        regenerateToken: Boolean = true
    ): Map<String, Any?> {
        userMutex.lock()
        try {
            user.last_login_at = System.currentTimeMillis()
            if (regenerateToken) {
                user.token = genEncryptedPassword(user.username, System.currentTimeMillis().toString())
                var tokenMap: MutableMap<String, Long>? = null
                val expire = System.currentTimeMillis() + loginExpireDays * 86400 * 1000
                if (user.token_map != null) {
                    tokenMap = user.token_map as? MutableMap<String, Long>
                }
                if (tokenMap == null) {
                    tokenMap = mutableMapOf(user.token to expire)
                } else {
                    tokenMap[user.token] = expire
                }
                tokenMap.values.removeAll { it < user.last_login_at }
                val policy = LicenseService.policy(context.request().host())
                val sessionLimit = policy.maxSessionsPerUser
                if (sessionLimit > 0 && tokenMap.size > sessionLimit) {
                    val removeCount = tokenMap.size - sessionLimit
                    tokenMap.entries
                        .filter { it.key != user.token }
                        .sortedBy { it.value }
                        .take(removeCount)
                        .map { it.key }
                        .forEach { tokenMap.remove(it) }
                }
                user.token_map = tokenMap
            }
            var userMap: MutableMap<String, Map<String, Any>> = linkedMapOf()
            val userMapJson = asJsonObject(getStorage("data", "users"))
            if (userMapJson != null) {
                userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
            }
            userMap[user.username] = user.toMap()
            saveStorage("data", "users", value = Json.encode(userMap))
            val loginData = formatUser(user)
            context.session().put("username", user.username)
            context.session().put("authFingerprint", UserSessionSafetyPolicy.sessionFingerprint(user))
            context.put("username", user.username)
            return loginData
        } finally {
            userMutex.unlock()
        }
    }

    suspend fun checkAuth(context: RoutingContext): Boolean {
        if (!appConfig.secure) {
            return true
        }
        val username = context.session().get<String>("username") ?: ""
        val sessionFingerprint = context.session().get<String>("authFingerprint") ?: ""
        val userInfo = getUserInfoClass(username)
        if (userInfo != null && UserSessionSafetyPolicy.isSessionValid(userInfo, sessionFingerprint)) {
            context.put("username", userInfo.username)
            context.put("userInfo", userInfo)
            return true
        }
        val accessToken = context.queryParam("accessToken").firstOrNull() ?: ""
        /* openApi 关闭时只允许会话 Cookie 鉴权，令牌不能绕过许可证的开放 API 开关。 */
        val openApiAllowed = LicenseService.policy(context.request().host()).feature("openApi")
        if (!accessToken.isNullOrEmpty() && openApiAllowed) {
            var userMap: MutableMap<String, Map<String, Any>> = LinkedHashMap()
            val userMapJson = asJsonObject(getStorage("data", "users"))
            if (userMapJson != null) {
                userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
            }
            val split = accessToken.split(":")
            if (split.size >= 2) {
                val _username = split[0]
                val token = split[1]
                val existedUser = userMap[_username]?.toDataClass<User>()
                if (existedUser != null) {
                    var isLogin = 0
                    if (!token.isNullOrEmpty()) {
                        if (!existedUser.token.isNullOrEmpty() && existedUser.token == token) {
                            isLogin = 1
                        }
                        if (isLogin == 0 && existedUser.token_map != null) {
                            val tokenMap = existedUser.token_map as? MutableMap<String, Long>
                            if (tokenMap != null && tokenMap.containsKey(token)) {
                                if (tokenMap.getOrDefault(token, 0L) > System.currentTimeMillis()) {
                                    isLogin = 1
                                    tokenMap[token] =
                                        System.currentTimeMillis() + loginExpireDays * 86400 * 1000L
                                } else {
                                    tokenMap.remove(token)
                                }
                                existedUser.token_map = tokenMap
                            }
                        }
                    }
                    if (isLogin != 0) {
                        saveUserSession(context, existedUser, false)
                        context.put("username", existedUser.username)
                        context.put("userInfo", existedUser)
                    }
                    return isLogin != 0
                }
            }
        }
        return false
    }

    fun checkManagerAuth(context: RoutingContext): Boolean {
        val secureKey = context.queryParam("secureKey").firstOrNull().orEmpty()
        if (ManagerAuthPolicy.verify(appConfig.secure, appConfig.secureKey, secureKey)) {
            val userNS = context.queryParam("userNS").firstOrNull()
            if (!userNS.isNullOrEmpty() && !SafePathSegment.isValid(userNS)) {
                context.remove<Any>("userNameSpace")
                return false
            }
            if (!userNS.isNullOrEmpty()) {
                context.put("userNameSpace", userNS)
            } else {
                context.remove<Any>("userNameSpace")
            }
            return true
        }
        return false
    }

    fun getUserNameSpace(context: RoutingContext): String {
        if (!appConfig.secure) {
            return "default"
        }
        val requestedNamespace = context.queryParam("userNS").firstOrNull()
        if (!requestedNamespace.isNullOrEmpty() && !SafePathSegment.isValid(requestedNamespace)) {
            throw IllegalArgumentException("非法用户名空间")
        }
        checkManagerAuth(context)
        val userNS: String? = context.get<String>("userNameSpace")
        if (!userNS.isNullOrEmpty() && SafePathSegment.isValid(userNS)) {
            return userNS
        }
        val username: String? = context.get<String>("username")
        if (!username.isNullOrEmpty()) {
            if (!SafePathSegment.isValid(username)) {
                throw IllegalArgumentException("非法用户存储空间")
            }
            return username
        }
        return "default"
    }

    fun getUserStorage(context: Any, vararg path: String): String? {
        var userNameSpace = ""
        when (context) {
            is RoutingContext -> userNameSpace = getUserNameSpace(context)
            is String -> userNameSpace = context
        }
        val pathParts = path
            .flatMap { it.split('/', '\\') }
            .filter { it.isNotBlank() }
            .toTypedArray()
        if (pathParts.isEmpty()) {
            return null
        }
        if (userNameSpace.isEmpty()) {
            return getStorage("data", *pathParts)
        }
        return getStorage("data", userNameSpace, *pathParts)
    }

    fun saveUserStorage(context: Any, path: String, value: Any) {
        var userNameSpace = ""
        when (context) {
            is RoutingContext -> userNameSpace = getUserNameSpace(context)
            is String -> userNameSpace = context
        }
        val pathParts = path.split('/', '\\').filter { it.isNotBlank() }.toTypedArray()
        if (pathParts.isEmpty()) {
            return
        }
        if (userNameSpace.isEmpty()) {
            saveStorage("data", *pathParts, value = value)
            return
        }
        saveStorage("data", userNameSpace, *pathParts, value = value)
    }

    fun getUserInfoClass(username: String): User? {
        val user = getUserInfoMap(username)?.toDataClass<User>()
        return user
    }

    fun getUserInfoMap(username: String): Map<String, Any>? {
        if (username.isNullOrEmpty()) {
            return null
        }
        var userMap: MutableMap<String, Map<String, Any>> = LinkedHashMap()
        val userMapJson = asJsonObject(getStorage("data", "users"))
        if (userMapJson != null) {
            userMap = userMapJson.map as MutableMap<String, Map<String, Any>>
        }
        return userMap.getOrDefault(username, null)
    }

    fun formatUser(userInfo: Any): Map<String, Any> {
        var user: User? = null
        if (userInfo !is User) {
            val userMap = userInfo as? Map<String, Any>
            if (userMap != null) {
                user = userMap.toDataClass<User>()
            }
        } else {
            user = userInfo
        }
        if (user == null) {
            return linkedMapOf()
        }
        return mutableMapOf(
            "username" to user.username,
            "lastLoginAt" to user.last_login_at,
            "accessToken" to "${user.username}:${user.token}",
            "enableWebdav" to user.enable_webdav,
            "enableLocalStore" to user.enable_local_store,
            "enableBookSource" to user.enable_book_source,
            "enableRssSource" to user.enable_rss_source,
            "bookSourceLimit" to user.book_source_limit,
            "bookLimit" to user.book_limit,
            "createdAt" to user.created_at
        )
    }

    fun getUserWebdavHome(context: Any): String {
        var prefix = getWorkDir("storage", "data")
        var userNameSpace = ""
        when (context) {
            is RoutingContext -> userNameSpace = getUserNameSpace(context)
            is String -> userNameSpace = context
        }
        if (userNameSpace.isNotEmpty()) {
            prefix = prefix + File.separator + userNameSpace
        }
        prefix = prefix + File.separator + "webdav"
        val file = File(prefix)
        if (!file.exists()) {
            file.mkdirs()
        }
        return prefix
    }

    fun getFileExt(url: String, defaultExt: String = ""): String {
        return FileUtils.getFileExtetion(url, defaultExt)
    }

    /**
     * 流式版 limitConcurrent：**每完成一个就回调一个**，不等整批。
     *
     * 原来那版是按批收集的 —— 一批 concurrentCount 个必须全部结束（被最慢的
     * 那个源拖住）才交出结果，再加上最多 8 轮，所以一次 429 个源的搜索在
     * 前端看来是「空白等 20 秒、然后几十本一起蹦出来」。
     *
     * 这里改成 Channel + 固定数量 worker：
     *   - worker 从 AtomicInteger 里领下标，跑完立刻 send
     *   - 收集端 for (item in channel) 收到就回调，SSE 那边可以立刻 write
     *   - 所有 worker 退出后 close(channel)，收集端自然结束
     *
     * 没有轮询、没有 delay(10)，也不存在「整批等最慢」的问题。
     */
    suspend fun limitConcurrentStream(
        concurrentCount: Int,
        startIndex: Int,
        endIndex: Int,
        handler: suspend CoroutineScope.(Int) -> Any?,
        onResult: suspend (Int, Any?) -> Unit
    ) = coroutineScope {
        if (startIndex >= endIndex) return@coroutineScope
        val total = endIndex - startIndex
        val workers = minOf(maxOf(concurrentCount, 1), total)
        val channel = Channel<Pair<Int, Any?>>(Channel.UNLIMITED)
        val next = AtomicInteger(startIndex)
        val remaining = AtomicInteger(workers)
        repeat(workers) {
            launch {
                try {
                    while (true) {
                        val i = next.getAndIncrement()
                        if (i >= endIndex) break
                        val r = try {
                            handler(i)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                        if (r != null) channel.send(i to r)
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0) channel.close()
                }
            }
        }
        for ((index, item) in channel) {
            onResult(index, item)
        }
    }

    suspend fun limitConcurrent(
        concurrentCount: Int,
        startIndex: Int,
        endIndex: Int,
        handler: suspend CoroutineScope.(Int) -> Any?
    ): Unit {
        limitConcurrent(concurrentCount, startIndex, endIndex, handler) { _, _ -> true }
    }

    suspend fun limitConcurrent(
        concurrentCount: Int,
        startIndex: Int,
        endIndex: Int,
        handler: suspend CoroutineScope.(Int) -> Any?,
        needContinue: (ArrayList<Any?>, Int) -> Boolean
    ) {
        var lastIndex = startIndex
        var loopCount = 0
        var resultCount = 0
        val loopStart = System.currentTimeMillis()
        var coroutineCount = 0
        val deferredList = arrayListOf<Deferred<Any?>>()
        while (true) {
            coroutineCount = deferredList.size
            if (coroutineCount < concurrentCount && lastIndex < endIndex) {
                do {
                    val i = lastIndex++
                    deferredList.add(async { handler(i) })
                } while (++coroutineCount < concurrentCount && lastIndex < endIndex)
            }
            val resultList = arrayListOf<Any?>()
            var stallSince = System.currentTimeMillis()
            while (resultList.size <= 0) {
                /*
                 * 没有任何待完成的 deferred 了，就不要再等。
                 *
                 * 原来这里没有出口：只有当某个 deferred **完成**时才会跳出。
                 * 如果剩下的 deferred 全部被取消（比如上游协程被取消、或书源
                 * 请求被中断），它们会被 continue 掉、不进 stillDeferredList，
                 * 于是 deferredList 被清空、resultList 永远是 0 —— 这里就变成
                 * 一个每 10 毫秒转一圈的死循环，调用方协程永久挂起。
                 *
                 * 实测后果：搜过一次书之后 getBookshelf 就再也不返回（它正是用
                 * limitConcurrent 遍历书架），而 getSystemInfo / getBookSources
                 * 这些不走这个函数的接口一切正常 —— 看起来像「后端挂了」，
                 * 其实是这一个函数卡住了。
                 */
                if (deferredList.isEmpty()) {
                    break
                }
                /*
                 * 还有一个洞：只要有任何一个 deferred **永远不完成**（比如某本书
                 * 的章节解析卡在网络上），这个内层循环就会一直转下去 —— 虽然
                 * delay(10) 不烧 CPU，但调用方协程永不返回。getBookshelf 正是用
                 * 这个函数遍历 169 本书，一本书卡住就等于整个书架打不开。
                 *
                 * 加一个停滞超时：30 秒没有任何新结果就放弃等待，取消剩余任务，
                 * 把已经拿到的结果交出去。宁可少几本书，也不能让接口永远不返回。
                 */
                if (System.currentTimeMillis() - stallSince > 30_000) {
                    logger.warn {
                        "limitConcurrent 停滞 30 秒无新结果，放弃剩余 " +
                            deferredList.size + " 个任务"
                    }
                    deferredList.forEach { it.cancel() }
                    deferredList.clear()
                    break
                }
                delay(10)
                val stillDeferredList = arrayListOf<Deferred<Any?>>()
                for (i in deferredList.indices) {
                    try {
                        val deferred = deferredList[i]
                        if (deferred.isCompleted) {
                            resultCount++
                            resultList.add(deferred.getCompleted())
                            stallSince = System.currentTimeMillis()
                            continue
                        }
                        if (!deferred.isCancelled) {
                            stillDeferredList.add(deferred)
                            continue
                        }
                        resultCount++
                    } catch (e: Exception) {
                    }
                }
                deferredList.clear()
                deferredList.addAll(stillDeferredList)
            }
            if (resultCount / concurrentCount > loopCount) {
                loopCount = resultCount / concurrentCount
                val costTime = System.currentTimeMillis() - loopStart
                logger.info(
                    "Loop: {} concurrentCount: {} lastIndex: {} endIndex: {} costTime: {} ms deferredList size: {}",
                    loopCount, coroutineCount, lastIndex, endIndex, costTime, deferredList.size
                )
            }
            /*
             * 每一轮都要回调 needContinue —— 不能只在最后调一次。
             *
             * 原来这里只有末尾那一次调用。实测：缓存一本 3099 章的书，后端跑了
             * 128 轮、每轮都有进度，但 needContinue 只在结束时被调用 **1 次**
             * （日志里 `Loop: 128 list.size: 24 result: {cachedCount=3099…}`，
             * 三个请求三条，都是一次性带着最终值）。
             *
             * 后果是调用方写的进度推送（cacheBookSSE 里那条 `data: {cachedCount}`
             * 响应、前端 `message` 监听）永远不会中途触发 —— 用户在整个缓存期间
             * 只看到一个转圈，不知道走了多少、还要多久。
             *
             * 返回值本来就叫 needContinue：false 表示调用方不想再继续了
             * （客户端断开、结果够了）。既然给了这个信号，就该每轮都给。
             */
            if (!needContinue(resultList, loopCount)) {
                // 调用方要求停止：取消还没跑完的，把已拿到的结果交出去
                deferredList.forEach { it.cancel() }
                deferredList.clear()
                break
            }
            if (lastIndex < endIndex) {
                continue
            }
            val tailResults = arrayListOf<Any?>()
            for (i in deferredList.indices) {
                try {
                    tailResults.add(deferredList[i].await())
                } catch (e: Exception) {
                }
            }
            deferredList.clear()
            // 这一批是在最后一个下标派发后才完成的：此前 needContinue 只拿到了
            // 先完成的子集。尾部结果必须再回传一次，否则换源搜索等调用方会丢掉
            // 慢源（尤其是队列里最后一个源）的结果。
            if (tailResults.isNotEmpty()) {
                needContinue(tailResults, loopCount)
            }
            break
        }
    }
    /**
     * 把用户提供的相对路径解析到「某个根目录」下面，并保证结果**没有跑出根目录**。
     *
     * 为什么需要它：
     *   原来有几处是这样建路径的 ——
     *       if (!url.startsWith("/assets/" + userNameSpace + '/')) 拒绝
     *       File(getWorkDir("storage$url"))
     *   前缀检查只能挡住「不以自己命名空间开头」的串，挡不住
     *       /assets/B/../A/别的用户的文件
     *   ——前缀成立，但 `..` 把路径带出了自己的目录。实测确认可以跨用户
     *   删除文件（deleteFile），也可以把别人的文件复制进自己的本地书再删掉
     *   （saveBook 的本地书导入分支）。
     *
     * 做法：先用 canonicalFile 把 `..` 和符号链接全部解析掉，再比较前缀。
     * 越界返回 null，调用方必须当成「参数错误」处理，不要继续往下走。
     */
    /**
     * 挑出**真正**该书源表文件。
     *
     * 原来各处都是「用户文件存在就用，不存在才回退 default」：
     *
     *     var bookSourceFile = getStorageFile("data", userNameSpace, "bookSource")
     *     if (!bookSourceFile.exists()) bookSourceFile = getStorageFile("data", "default", "bookSource")
     *
     * 实测踩到：用户目录下那份 `bookSource.json` 只有 414 字节、内容是**一本书的
     * 候选源列表**（SearchBook[]，没有 bookSourceUrl 字段）。文件存在，于是永远
     * 不回退；而 `getBookSourceMap` 那边有正确回退、拿到 429 条。两边对不上，
     * 结果 searchBookMultiSSE 读到第 7 个索引就解析为空，把 `maxSize` 定在那里
     * —— **全源搜索 0.1 秒返回 0 本**，看起来像「搜不出东西」。
     *
     * 判据改成「内容对不对」：第一个元素带 bookSourceUrl 才算书源表。
     */
    protected fun resolveBookSourceFile(userNameSpace: String): File? {
        val userFile = getStorageFile("data", userNameSpace, "bookSource")
        val defaultFile = getStorageFile("data", "default", "bookSource")
        if (!userFile.exists()) {
            getStorage("data", userNameSpace, "bookSource")
        }
        if (userFile.exists() && isBookSourceTable(userFile)) return userFile
        if (!defaultFile.exists()) {
            getStorage("data", "default", "bookSource")
        }
        if (defaultFile.exists()) return defaultFile
        return if (userFile.exists()) userFile else null
    }

    /** 只读第一个对象，判断这是不是书源表。大文件也只是一次极小读取。 */
    private fun isBookSourceTable(file: File): Boolean {
        return try {
            com.fasterxml.jackson.databind.ObjectMapper().factory.createParser(file).use { parser ->
                if (parser.nextToken() != com.fasterxml.jackson.core.JsonToken.START_ARRAY) {
                    return false
                }
                while (parser.nextToken() != com.fasterxml.jackson.core.JsonToken.END_ARRAY) {
                    if (parser.currentToken() == com.fasterxml.jackson.core.JsonToken.START_OBJECT) {
                        val node = parser.readValueAsTree<com.fasterxml.jackson.databind.JsonNode>()
                        // 字段存在还不够 —— 值也不能是空的，否则是一张「没人能用」的表
                        return !node.get("bookSourceUrl")?.asText().isNullOrBlank()
                    }
                }
                false
            }
        } catch (e: Throwable) {
            false
        }
    }

    protected fun resolveUnder(
        rootDir: File,
        relative: String,
        allowRoot: Boolean = true
    ): File? {
        return try {
            val root = rootDir.canonicalFile
            val target = File(root, relative.trimStart('/', '\\')).canonicalFile
            val rootPath = root.path
            when {
                target.path == rootPath -> if (allowRoot) root else null
                target.path.startsWith(rootPath + File.separator) -> target
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }


}
