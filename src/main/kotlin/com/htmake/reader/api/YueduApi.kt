package com.htmake.reader.api

import com.htmake.reader.SpringEvent
import com.htmake.reader.api.controller.BookController
import com.htmake.reader.api.controller.BookGroupController
import com.htmake.reader.api.controller.BookSourceController
import com.htmake.reader.api.controller.BookmarkController
import com.htmake.reader.api.controller.FileController
import com.htmake.reader.api.controller.HttpTTSController
import com.htmake.reader.api.controller.LicenseController
import com.htmake.reader.api.controller.MediaPlaybackController
import com.htmake.reader.api.controller.ReplaceRuleController
import com.htmake.reader.api.controller.RssSourceController
import com.htmake.reader.api.controller.UserController
import com.htmake.reader.api.controller.WebdavController
import com.htmake.reader.config.AppConfig
import com.htmake.reader.config.BookConfig
import com.htmake.reader.init.ReaderAdapter
import com.htmake.reader.utils.MongoManager
import com.htmake.reader.utils.RemoteWebview
import com.htmake.reader.utils.SpringContextUtils
import com.htmake.reader.license.LicenseService
import com.htmake.reader.utils.getTraceId
import com.htmake.reader.utils.getWorkDir
import com.htmake.reader.utils.success
import com.htmake.reader.verticle.RestVerticle
import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.help.MediaByteRange
import io.legado.app.help.MediaProbe
import io.legado.app.help.MediaRangeResult
import io.legado.app.help.MediaTypeDetector
import io.vertx.core.buffer.Buffer
import io.vertx.core.http.HttpMethod
import io.vertx.core.net.impl.URIDecoder
import io.vertx.ext.web.Router
import io.vertx.ext.web.RoutingContext
import io.vertx.ext.web.handler.StaticHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.slf4j.MDCContext
import mu.KLogger
import mu.KotlinLogging
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.io.File
import java.net.URLDecoder
import java.util.Calendar

private val logger: KLogger = KotlinLogging.logger { }

@Component
open class YueduApi : RestVerticle() {

    @Autowired
    private lateinit var appConfig: AppConfig

    @Autowired
    private lateinit var env: Environment

    override suspend fun initRouter(router: Router) {
        setupPort()
        WebviewOriginPolicy.setTrustedProxies(appConfig.trustedProxies)
        if (!appConfig.mongoUri.isNullOrEmpty()) {
            MongoManager.connect(appConfig.mongoUri)
        }
        if (!appConfig.remoteWebviewApi.isNullOrEmpty()) {
            RemoteWebview.setRemoteApi(appConfig.remoteWebviewApi)
            // 浏览器直通的 WebSocket 转发在 RestVerticle 的 webSocketHandler 里处理，
            // 那里能绕过全局 BodyHandler，router 里做不到。
        }
        ReaderAdapterHelper.setAdapter(ReaderAdapter)
        migration()
        /* index.html 和 service-worker.js 绝对不能长缓存 —— 它们是「入口」
           和「更新检查器」。Vert.x 的 StaticHandler 默认 maxAgeSeconds=86400
           且 cachingEnabled=true（新版还会加 immutable），会让浏览器 24 小时
           内连重新验证都不做。而前端用的是 [contenthash] 文件名，
           入口 HTML 不更新 = 用户永远拿不到新版本。

           所以：这两个路径单独注册一条不缓存的 handler，放在兜底的通配路由
           之前（Vert.x 按注册顺序匹配）。其余静态资源文件名带 hash，
           用默认的 immutable 长缓存是正确且高效的。 */
        val noStoreHeader = io.vertx.core.Handler<RoutingContext> { ctx ->
            ctx.response().putHeader(
                "Cache-Control",
                "no-cache, no-store, must-revalidate"
            )
            ctx.response().putHeader("Pragma", "no-cache")
            ctx.next()
        }
        val immutableHeader = io.vertx.core.Handler<RoutingContext> { ctx ->
            ctx.response().putHeader("Cache-Control", "public, max-age=31536000, immutable")
            ctx.next()
        }
        val revalidateHeader = io.vertx.core.Handler<RoutingContext> { ctx ->
            ctx.response().putHeader("Cache-Control", "no-cache")
            ctx.next()
        }

        val noCacheStatic = StaticHandler.create("web")
            .setDefaultContentEncoding("UTF-8")
            .setCachingEnabled(false)
        for (path in listOf("/", "/index.html")) {
            router.route(path).handler(noStoreHeader).handler(noCacheStatic)
        }
        /*
         * 这些根路径文件没有可保留的通配路径参数；复用 StaticHandler 会被它按
         * 空路径重定位成 index.html。显式读取打包资源，避免把首页当作 Worker
         * 或 manifest 返回。
         */
        router.route("/sw.js")
            .handler(noStoreHeader)
            .handler { ctx ->
                serveBundledWebResource(ctx, "web/sw.js", "application/javascript; charset=UTF-8")
            }
        router.route("/service-worker.js")
            .handler(noStoreHeader)
            .handler { ctx ->
                serveBundledWebResource(ctx, "web/sw.js", "application/javascript; charset=UTF-8")
            }
        router.route("/manifest.json")
            .handler(revalidateHeader)
            .handler { ctx ->
                serveBundledWebResource(ctx, "web/manifest.json", "application/manifest+json; charset=UTF-8")
            }
        for (path in listOf("/js/*", "/css/*", "/vendor/*")) {
            router.route(path).handler(immutableHeader).handler(noCacheStatic)
        }
        for (path in listOf("/static/*")) {
            router.route(path).handler(revalidateHeader).handler(noCacheStatic)
        }
        /*
         * StaticHandler 会按当前 Route 的 `*` 参数重写相对路径；如果继续用
         * `web` 作为根，`/bookSourceDebug/index.html` 会落到 `web/index.html`
         * 而返回主应用。这里把根限定到独立调试目录，既保留 no-cache，
         * 也保持原 JAR 的独立调试页面。
         */
        router.route("/bookSourceDebug/*")
            .handler(revalidateHeader)
            .handler(
                StaticHandler.create("web/bookSourceDebug")
                    .setDefaultContentEncoding("UTF-8")
                    .setCachingEnabled(false)
            )
        router.route("/*").handler(StaticHandler.create("web").setDefaultContentEncoding("UTF-8"))
        val assetsDir = getWorkDir("storage", "assets")
        val assetsDirFile = File(assetsDir)
        if (!assetsDirFile.exists()) {
            assetsDirFile.mkdirs()
        }
        val assetsCss = getWorkDir("storage", "assets", "reader.css")
        val assetsCssFile = File(assetsCss)
        if (!assetsCssFile.exists()) {
            assetsCssFile.writeText("/* 在此处可以编写CSS样式来自定义页面 */")
        }
        val assetsRoot = try { assetsDirFile.canonicalFile } catch (_: Exception) { assetsDirFile.absoluteFile }
        val legacyAssetsRoot = try {
            File(getWorkDir("storage", "data", "assets")).canonicalFile
        } catch (_: Exception) {
            File(getWorkDir("storage", "data", "assets")).absoluteFile
        }
        if (legacyAssetsRoot.isDirectory) {
            /*
             * 兼容旧数据目录：历史上部分封面落盘在 storage/data/assets/<user>/covers，
             * 但 /assets 路由只读 storage/assets。文件仍在，却会让书架封面全变 404。
             * 仅当主目录没有该文件时只读回退到 data/assets，不复制、不修改用户目录。
             */
            router.route("/assets/*").handler { ctx ->
                serveLegacyAsset(ctx, assetsRoot, legacyAssetsRoot)
            }
        }
        router.route("/assets/*").handler(
            StaticHandler.create().setAllowRootFileSystemAccess(true).setWebRoot(assetsDir)
                .setDefaultContentEncoding("UTF-8")
        )
        var dataDir = getWorkDir("storage", "data")
        router.route("/book-assets/*").handler { ctx ->
            var path = ctx.request().path().replace("/book-assets/", "/", true)
            path = URIDecoder.decodeURIComponent(path, false)
            val file = resolveBookAsset(dataDir, path)
            if (file != null && file.isFile) {
                val method = ctx.request().method().name()
                if (method == "GET" || method == "HEAD") {
                    val probe = MediaTypeDetector.detect(file)
                    if (probe != null && probe.isStreamableMedia) {
                        serveMediaAsset(ctx, file, probe)
                        return@handler
                    }
                }
                if (path.endsWith("html", true) || path.endsWith("htm", true)) {
                    if (ctx.queryParam("__reader_sandbox").firstOrNull() == "1") {
                        val original = file.readText()
                        val cleaned = BookConfig.stripInjectedJavascript(original)
                        if (cleaned != original) {
                            serveSandboxedHtml(ctx, file, cleaned)
                            return@handler
                        }
                    } else {
                        /* 保留旧 WebView/原版前端的注入 postMessage 协议。 */
                        BookConfig.injectJavascriptToEpubChapter(file.toString())
                    }
                }
            }
            ctx.next()
        }
        router.route("/book-assets/*").handler(
            StaticHandler.create().setAllowRootFileSystemAccess(true).setWebRoot(dataDir)
                .setDefaultContentEncoding("UTF-8")
        )
        router.route("/epub/*").handler { it ->
            var path = it.request().path().replace("/epub/", "/", true)
            path = URLDecoder.decode(path, "UTF-8")
            if (path.endsWith("html", true)) {
                val filePath = File(dataDir + path)
                if (filePath.exists()) {
                    BookConfig.injectJavascriptToEpubChapter(filePath.toString())
                }
            }
            it.next()
        }
        router.route("/epub/*").handler(
            StaticHandler.create().setAllowRootFileSystemAccess(true).setWebRoot(dataDir)
                .setDefaultContentEncoding("UTF-8")
        )
        router.route("/simple-web").handler { it ->
            val path = it.request().path()
            if (path.endsWith("/simple-web")) {
                it.response().putHeader(
                    "Location",
                    URLDecoder.decode(it.request().absoluteURI(), "UTF-8")
                        .replace("/simple-web", "/simple-web/")
                ).setStatusCode(302).end()
            } else {
                it.next()
            }
        }
        router.route("/simple-web/*").handler { it ->
            val policy = LicenseService.policy(it.request().host())
            if (!policy.feature("simpleWeb")) {
                it.response().putHeader("content-type", "text/html; charset=UTF-8")
                    .setStatusCode(403)
                    .end("<html><head><title>未开启简易网页版</title></head><body><div style='text-align:center;padding:30px 0;'>当前许可证未开启简易网页版 / Kindle 端功能。</div></body></html>")
            } else {
                it.next()
            }
        }
        router.route("/simple-web/*").handler(
            StaticHandler.create("simple-web").setDefaultContentEncoding("UTF-8")
        )
        router.route("/reader3/*").handler { ctx ->
            val path = ctx.request().path()
            if (path.startsWith("/reader3/license/")) {
                ctx.next()
                return@handler
            }
            val policy = LicenseService.policy(ctx.request().host())
            val origin = ctx.request().getHeader("Origin")
            if (!LicenseService.originAllowed(policy, origin)) {
                ctx.response().setStatusCode(403)
                    .putHeader("Content-Type", "application/json; charset=UTF-8")
                    .end("{\"isSuccess\":false,\"errorMsg\":\"当前许可证不允许该 Origin\",\"data\":null}")
                return@handler
            }
            if (policy.requireHttps && !isHttpsRequest(ctx)) {
                ctx.response().setStatusCode(426)
                    .putHeader("Content-Type", "application/json; charset=UTF-8")
                    .end("{\"isSuccess\":false,\"errorMsg\":\"当前许可证要求使用 HTTPS\",\"data\":null}")
                return@handler
            }
            val remoteIp = ctx.request().remoteAddress()?.host()
            if (!LicenseService.ipAllowed(policy, remoteIp)) {
                ctx.response().setStatusCode(403)
                    .putHeader("Content-Type", "application/json; charset=UTF-8")
                    .end("{\"isSuccess\":false,\"errorMsg\":\"当前许可证不允许该访问 IP\",\"data\":null}")
                return@handler
            }
            if (policy.maxApiRequestsPerMinute > 0 && ctx.request().method().name() != "OPTIONS") {
                val username = runCatching { ctx.session()?.get<String>("username") }.getOrNull()
                val rateKey = listOf(username.orEmpty().ifEmpty { remoteIp ?: "unknown" }, ctx.request().host() ?: "").joinToString("|")
                if (!LicenseService.tryConsumeApiRequest(rateKey, policy.maxApiRequestsPerMinute)) {
                    ctx.response().setStatusCode(429)
                        .putHeader("Content-Type", "application/json; charset=UTF-8")
                        .end("{\"isSuccess\":false,\"errorMsg\":\"已达到许可证规定的每分钟 API 请求上限\",\"data\":null}")
                    return@handler
                }
            }
            ctx.next()
        }
        router.get("/reader3/getSystemInfo").coroutineHandler { it ->
            getSystemInfo(it)
        }
        val bookController = BookController(coroutineContext)
        val bookGroupController = BookGroupController(coroutineContext)
        val bookSourceController = BookSourceController(coroutineContext)
        val rssSourceController = RssSourceController(coroutineContext)
        val userController = UserController(coroutineContext)
        val webdavController = WebdavController(coroutineContext, router) { ctx, error ->
            onHandlerError(ctx, error)
        }
        val replaceRuleController = ReplaceRuleController(coroutineContext)
        val bookmarkController = BookmarkController(coroutineContext)
        val fileController = FileController(coroutineContext)
        val licenseController = LicenseController(coroutineContext)
        val httpTTSController = HttpTTSController(coroutineContext)
        val mediaPlaybackController = MediaPlaybackController(coroutineContext)
        router.post("/reader3/saveBookSource").coroutineHandler { it ->
            bookSourceController.saveBookSource(it)
        }
        router.post("/reader3/saveBookSources").coroutineHandler { it ->
            bookSourceController.saveBookSources(it)
        }
        router.get("/reader3/getBookSource").coroutineHandler { it ->
            bookSourceController.getBookSource(it)
        }
        router.post("/reader3/getBookSource").coroutineHandler { it ->
            bookSourceController.getBookSource(it)
        }
        router.get("/reader3/getBookSources").coroutineHandler { it ->
            bookSourceController.getBookSources(it)
        }
        router.post("/reader3/getBookSources").coroutineHandler { it ->
            bookSourceController.getBookSources(it)
        }
        router.post("/reader3/deleteAllBookSources").coroutineHandler { it ->
            bookSourceController.deleteAllBookSources(it)
        }
        router.post("/reader3/deleteBookSource").coroutineHandler { it ->
            bookSourceController.deleteBookSource(it)
        }
        router.post("/reader3/deleteBookSources").coroutineHandler { it ->
            bookSourceController.deleteBookSources(it)
        }
        router.post("/reader3/readSourceFile").coroutineHandler { it ->
            bookSourceController.readSourceFile(it)
        }
        router.post("/reader3/saveFromRemoteSource").coroutineHandlerWithoutRes { it ->
            bookSourceController.saveFromRemoteSource(it)
        }
        router.post("/reader3/setAsDefaultBookSources").coroutineHandler { it ->
            bookSourceController.setAsDefaultBookSources(it)
        }
        router.post("/reader3/deleteUserBookSource").coroutineHandler { it ->
            bookSourceController.deleteUserBookSource(it)
        }
        router.post("/reader3/deleteBookSourcesFile").coroutineHandler { it ->
            bookSourceController.deleteBookSourcesFile(it)
        }
        router.get("/reader3/getBookshelf").coroutineHandler { it ->
            bookController.getBookshelf(it)
        }
        router.get("/reader3/getShelfBook").coroutineHandler { it ->
            bookController.getShelfBook(it)
        }
        router.post("/reader3/saveBook").coroutineHandler { it ->
            bookController.saveBook(it)
        }
        router.post("/reader3/deleteBook").coroutineHandler { it ->
            bookController.deleteBook(it)
        }
        router.post("/reader3/deleteBooks").coroutineHandler { it ->
            bookController.deleteBooks(it)
        }
        router.post("/reader3/getInvalidBookSources").coroutineHandler { it ->
            bookController.getInvalidBookSources(it)
        }
        router.post("/reader3/exploreBook").coroutineHandler { it ->
            bookController.exploreBook(it)
        }
        router.get("/reader3/exploreBook").coroutineHandler { it ->
            bookController.exploreBook(it)
        }
        router.get("/reader3/searchBook").coroutineHandler { it ->
            bookController.searchBook(it)
        }
        router.post("/reader3/searchBook").coroutineHandler { it ->
            bookController.searchBook(it)
        }
        router.get("/reader3/searchBookMulti").coroutineHandler { it ->
            bookController.searchBookMulti(it)
        }
        router.post("/reader3/searchBookMulti").coroutineHandler { it ->
            bookController.searchBookMulti(it)
        }
        router.get("/reader3/searchBookMultiSSE").coroutineHandlerWithoutRes { it ->
            bookController.searchBookMultiSSE(it)
        }
        router.get("/reader3/getBookInfo").coroutineHandler { it ->
            bookController.getBookInfo(it)
        }
        router.post("/reader3/getBookInfo").coroutineHandler { it ->
            bookController.getBookInfo(it)
        }
        router.get("/reader3/getChapterList").coroutineHandler { it ->
            bookController.getChapterList(it)
        }
        router.post("/reader3/getChapterList").coroutineHandler { it ->
            bookController.getChapterList(it)
        }
        router.get("/reader3/getBookContent").coroutineHandler { it ->
            bookController.getBookContent(it)
        }
        router.post("/reader3/getBookContent").coroutineHandler { it ->
            bookController.getBookContent(it)
        }
        router.post("/reader3/payAction").coroutineHandler { it ->
            bookController.runPayAction(it)
        }
        router.post("/reader3/callBack").coroutineHandler { it ->
            bookController.dispatchSourceCallback(it)
        }
        router.get("/reader3/mediaPlayback/pull").coroutineHandler { it ->
            mediaPlaybackController.pullMediaPlaybackEvent(it)
        }
        router.post("/reader3/saveBookContent").coroutineHandler { it ->
            bookController.saveBookContent(it)
        }
        router.post("/reader3/saveBookProgress").coroutineHandler { it ->
            bookController.saveBookProgress(it)
        }
        router.get("/reader3/cover").coroutineHandlerWithoutRes { it ->
            bookController.getBookCover(it)
        }
        router.get("/reader3/searchBookSource").coroutineHandler { it ->
            bookController.searchBookSource(it)
        }
        router.post("/reader3/searchBookSource").coroutineHandler { it ->
            bookController.searchBookSource(it)
        }
        router.get("/reader3/getAvailableBookSource").coroutineHandler { it ->
            bookController.getAvailableBookSource(it)
        }
        router.post("/reader3/getAvailableBookSource").coroutineHandler { it ->
            bookController.getAvailableBookSource(it)
        }
        router.get("/reader3/searchBookSourceSSE").coroutineHandlerWithoutRes { it ->
            bookController.searchBookSourceSSE(it)
        }
        router.get("/reader3/setBookSource").coroutineHandler { it ->
            bookController.setBookSource(it)
        }
        router.post("/reader3/setBookSource").coroutineHandler { it ->
            bookController.setBookSource(it)
        }
        router.post("/reader3/saveBookGroupId").coroutineHandler { it ->
            bookController.saveBookGroupId(it)
        }
        router.post("/reader3/addBookGroupMulti").coroutineHandler { it ->
            bookController.addBookGroupMulti(it)
        }
        router.post("/reader3/removeBookGroupMulti").coroutineHandler { it ->
            bookController.removeBookGroupMulti(it)
        }
        router.post("/reader3/importBookPreview").coroutineHandler { it ->
            bookController.importBookPreview(it)
        }
        router.post("/reader3/refreshLocalBook").coroutineHandler { it ->
            bookController.refreshLocalBook(it)
        }
        router.get("/reader3/getTxtTocRules").coroutineHandler { it ->
            bookController.getTxtTocRules(it)
        }
        router.post("/reader3/getChapterListByRule").coroutineHandler { it ->
            bookController.getChapterListByRule(it)
        }
        router.get("/reader3/getBookGroups").coroutineHandler { it ->
            bookGroupController.list(it)
        }
        router.post("/reader3/saveBookGroup").coroutineHandler { it ->
            bookGroupController.save(it)
        }
        router.post("/reader3/deleteBookGroup").coroutineHandler { it ->
            bookGroupController.delete(it)
        }
        router.post("/reader3/saveBookGroupOrder").coroutineHandler { it ->
            bookGroupController.saveBookGroupOrder(it)
        }
        router.get("/reader3/bookSourceDebugSSE").coroutineHandlerWithoutRes { it ->
            bookController.bookSourceDebugSSE(it)
        }
        router.get("/reader3/cacheBookSSE").coroutineHandlerWithoutRes { it ->
            bookController.cacheBookSSE(it)
        }
        router.post("/reader3/cacheBookOnServer").coroutineHandler { it ->
            bookController.cacheBookOnServer(it)
        }
        router.get("/reader3/getShelfBookWithCacheInfo").coroutineHandler { it ->
            bookController.getShelfBookWithCacheInfo(it)
        }
        router.post("/reader3/deleteBookCache").coroutineHandler { it ->
            bookController.deleteBookCache(it)
        }
        router.post("/reader3/exportBook").coroutineHandlerWithoutRes { it ->
            bookController.exportBook(it)
        }
        router.get("/reader3/exportBook").coroutineHandlerWithoutRes { it ->
            bookController.exportBook(it)
        }
        router.get("/reader3/searchBookContent").coroutineHandler { it ->
            bookController.searchBookContent(it)
        }
        router.post("/reader3/searchBookContent").coroutineHandler { it ->
            bookController.searchBookContent(it)
        }
        router.post("/reader3/backupToMongodb").coroutineHandler { it ->
            bookController.backupToMongodb(it)
        }
        router.post("/reader3/restoreFromMongodb").coroutineHandler { it ->
            bookController.restoreFromMongodb(it)
        }
        router.post("/reader3/book/saveBookConfig").coroutineHandler { it ->
            bookController.saveBookConfig(it)
        }
        router.get("/reader3/book/tts").coroutineHandlerWithoutRes { it ->
            bookController.textToSpeech(it)
        }
        router.post("/reader3/book/tts").coroutineHandlerWithoutRes { it ->
            bookController.textToSpeech(it)
        }
        router.post("/reader3/uploadFile").coroutineHandler { it ->
            userController.uploadFile(it)
        }
        router.post("/reader3/deleteFile").coroutineHandler { it ->
            userController.deleteFile(it)
        }
        router.post("/reader3/login").coroutineHandler { it ->
            userController.login(it)
        }
        router.post("/reader3/logout").coroutineHandler { it ->
            userController.logout(it)
        }
        router.get("/reader3/getUserInfo").coroutineHandler { it ->
            userController.getUserInfo(it)
        }
        router.post("/reader3/saveUserConfig").coroutineHandler { it ->
            userController.saveUserConfig(it)
        }
        router.get("/reader3/getUserConfig").coroutineHandler { it ->
            userController.getUserConfig(it)
        }
        router.get("/reader3/getUserList").coroutineHandler { it ->
            userController.getUserList(it)
        }
        router.post("/reader3/deleteUsers").coroutineHandler { it ->
            userController.deleteUsers(it)
        }
        router.post("/reader3/clearInactiveUsers").coroutineHandler { it ->
            userController.clearInactiveUsers(it)
        }
        router.post("/reader3/addUser").coroutineHandler { it ->
            userController.addUser(it)
        }
        router.post("/reader3/resetPassword").coroutineHandler { it ->
            userController.resetPassword(it)
        }
        router.post("/reader3/updateUser").coroutineHandler { it ->
            userController.updateUser(it)
        }
        router.get("/reader3/user/downloadBackupFile").coroutineHandlerWithoutRes { it ->
            userController.downloadBackupFile(it)
        }
        router.get("/reader3/license/status").coroutineHandler { it ->
            licenseController.getStatus(it)
        }
        router.post("/reader3/license/import").coroutineHandler { it ->
            licenseController.importLicense(it)
        }
        router.post("/reader3/license/remove").coroutineHandler { it ->
            licenseController.removeLicense(it)
        }
        router.post("/reader3/backupToWebdav").coroutineHandler { it ->
            webdavController.backupToWebdav(it)
        }
        router.get("/reader3/getRssSources").coroutineHandler { it ->
            rssSourceController.getRssSources(it)
        }
        router.post("/reader3/saveRssSource").coroutineHandler { it ->
            rssSourceController.saveRssSource(it)
        }
        router.post("/reader3/saveRssSources").coroutineHandler { it ->
            rssSourceController.saveRssSources(it)
        }
        router.post("/reader3/deleteRssSource").coroutineHandler { it ->
            rssSourceController.deleteRssSource(it)
        }
        router.get("/reader3/getRssArticles").coroutineHandler { it ->
            rssSourceController.getRssArticles(it)
        }
        router.post("/reader3/getRssArticles").coroutineHandler { it ->
            rssSourceController.getRssArticles(it)
        }
        router.get("/reader3/getRssContent").coroutineHandler { it ->
            rssSourceController.getRssContent(it)
        }
        router.post("/reader3/getRssContent").coroutineHandler { it ->
            rssSourceController.getRssContent(it)
        }
        router.get("/reader3/getReplaceRules").coroutineHandler { it ->
            replaceRuleController.list(it)
        }
        router.post("/reader3/saveReplaceRule").coroutineHandler { it ->
            replaceRuleController.save(it)
        }
        router.post("/reader3/saveReplaceRules").coroutineHandler { it ->
            replaceRuleController.saveMulti(it)
        }
        router.post("/reader3/deleteReplaceRule").coroutineHandler { it ->
            replaceRuleController.delete(it)
        }
        router.post("/reader3/deleteReplaceRules").coroutineHandler { it ->
            replaceRuleController.deleteMulti(it)
        }
        router.get("/reader3/getBookmarks").coroutineHandler { it ->
            bookmarkController.list(it)
        }
        router.post("/reader3/saveBookmark").coroutineHandler { it ->
            bookmarkController.save(it)
        }
        router.post("/reader3/saveBookmarks").coroutineHandler { it ->
            bookmarkController.saveMulti(it)
        }
        router.post("/reader3/deleteBookmark").coroutineHandler { it ->
            bookmarkController.delete(it)
        }
        router.post("/reader3/deleteBookmarks").coroutineHandler { it ->
            bookmarkController.deleteMulti(it)
        }
        router.get("/reader3/file/list").coroutineHandler { it ->
            fileController.list(it)
        }
        router.get("/reader3/file/get").coroutineHandler { it ->
            fileController.get(it)
        }
        router.post("/reader3/file/save").coroutineHandler { it ->
            fileController.save(it)
        }
        router.post("/reader3/file/mkdir").coroutineHandler { it ->
            fileController.mkdir(it)
        }
        router.get("/reader3/file/download").coroutineHandlerWithoutRes { it ->
            fileController.download(it)
        }
        router.post("/reader3/file/upload").coroutineHandler { it ->
            fileController.upload(it)
        }
        router.post("/reader3/file/delete").coroutineHandler { it ->
            fileController.delete(it)
        }
        router.post("/reader3/file/deleteMulti").coroutineHandler { it ->
            fileController.deleteMulti(it)
        }
        router.post("/reader3/file/importPreview").coroutineHandler { it ->
            fileController.importPreview(it)
        }
        router.post("/reader3/file/restore").coroutineHandler { it ->
            fileController.restore(it)
        }
        router.get("/reader3/file/parse").coroutineHandler { it ->
            fileController.parse(it)
        }
        router.post("/reader3/file/parse").coroutineHandler { it ->
            fileController.parse(it)
        }
        router.get("/reader3/httpTTS/list").coroutineHandler { it ->
            httpTTSController.list(it)
        }
        router.post("/reader3/httpTTS/save").coroutineHandler { it ->
            httpTTSController.save(it)
        }
        router.post("/reader3/httpTTS/saveMulti").coroutineHandler { it ->
            httpTTSController.saveMulti(it)
        }
        router.post("/reader3/httpTTS/delete").coroutineHandler { it ->
            httpTTSController.delete(it)
        }
        router.post("/reader3/httpTTS/deleteMulti").coroutineHandler { it ->
            httpTTSController.deleteMulti(it)
        }

    }

    private fun serveBundledWebResource(
        ctx: RoutingContext,
        resourcePath: String,
        contentType: String
    ) {
        val bytes = runCatching {
            javaClass.classLoader.getResourceAsStream(resourcePath)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null) {
            ctx.response().setStatusCode(404).end()
            return
        }
        ctx.response()
            .putHeader("Content-Type", contentType)
            .end(Buffer.buffer(bytes))
    }

    open suspend fun setupPort() {
        logger.info("port: {}", port)
        val serverPort = env.getProperty("reader.server.port", Int::class.java)
        logger.info("serverPort: {}", serverPort)
        if (serverPort != null && serverPort > 0) {
            port = serverPort
        }
    }

    private fun serveSandboxedHtml(ctx: RoutingContext, file: File, content: String) {
        val body = content.toByteArray(Charsets.UTF_8)
        val contentType = if (file.extension.equals("xhtml", ignoreCase = true)) {
            "application/xhtml+xml; charset=UTF-8"
        } else {
            "text/html; charset=UTF-8"
        }
        val response = ctx.response()
            .putHeader("Content-Type", contentType)
            .putHeader("Content-Length", body.size.toString())
            .putHeader("X-Content-Type-Options", "nosniff")
            .putHeader("Cache-Control", "no-store")
        if (ctx.request().method().name() == "HEAD") {
            response.end()
        } else {
            response.end(Buffer.buffer(body))
        }
    }

    open suspend fun migration() {
        try {
            val storageDir = File(getWorkDir("storage"))
            val dataDir = File(getWorkDir("storage", "data", "default"))
            if (!storageDir.exists()) {
                dataDir.mkdirs()
            } else if (!dataDir.exists()) {
                dataDir.mkdirs()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override val contextPath: String
        get() {
            val contextPath = env.getProperty("reader.server.contextPath", String::class.java)
            if (!contextPath.isNullOrEmpty()) {
                return contextPath
            }
            return ""
        }

    override fun started() {
        SpringContextUtils.getApplicationContext().publishEvent(SpringEvent(this, "READY", ""))
    }

    override fun onStartError() {
        logger.error("应用启动失败，请检查" + port + "端口是否被占用")
        SpringContextUtils.getApplicationContext()
            .publishEvent(SpringEvent(this, "START_ERROR", "应用启动失败，请检查" + port + "端口是否被占用"))
    }

    /**
     * 只读回退到旧版 storage/data/assets 封面目录。
     * 路径必须规范化并确认仍位于回退根目录内，避免借编码后的 ../ 读取其它数据。
     */
    private fun serveLegacyAsset(ctx: RoutingContext, primaryRoot: File, legacyRoot: File) {
        val method = ctx.request().method().name()
        if (method != "GET" && method != "HEAD") {
            ctx.next()
            return
        }
        val normalized = ctx.normalizedPath() ?: ""
        if (!normalized.startsWith("/assets/")) {
            ctx.next()
            return
        }
        val relative = normalized.substring("/assets/".length)
        if (relative.isEmpty()) {
            ctx.next()
            return
        }
        try {
            val primaryFile = File(primaryRoot, relative).canonicalFile
            if (primaryFile.toPath().startsWith(primaryRoot.toPath()) && primaryFile.isFile) {
                ctx.next()
                return
            }
            val legacyFile = File(legacyRoot, relative).canonicalFile
            if (!legacyFile.toPath().startsWith(legacyRoot.toPath()) || !legacyFile.isFile || legacyFile.length() <= 0L) {
                ctx.next()
                return
            }
            val contentType = sniffImageContentType(legacyFile)
            ctx.response().putHeader("Cache-Control", "public, max-age=86400")
            if (contentType != null) ctx.response().putHeader("Content-Type", contentType)
            if (method == "HEAD") {
                ctx.response().putHeader("Content-Length", legacyFile.length().toString()).end()
            } else {
                ctx.response().sendFile(legacyFile.path)
            }
        } catch (_: Exception) {
            ctx.next()
        }
    }

    private fun resolveBookAsset(dataDir: String, decodedPath: String): File? {
        return try {
            val root = File(dataDir).canonicalFile
            val target = File("$dataDir$decodedPath").canonicalFile
            if (!target.toPath().startsWith(root.toPath())) null else target
        } catch (_: Exception) {
            null
        }
    }

    private fun serveMediaAsset(ctx: RoutingContext, file: File, probe: MediaProbe) {
        val total = file.length()
        val response = ctx.response()
        response.putHeader("Accept-Ranges", "bytes")
        response.putHeader("Content-Type", probe.mimeType)
        response.putHeader("Cache-Control", "public, max-age=3600")
        val head = ctx.request().method().name() == "HEAD"
        when (val range = MediaByteRange.parse(ctx.request().getHeader("Range"), total)) {
            MediaRangeResult.Unsatisfiable -> {
                response.setStatusCode(416)
                    .putHeader("Content-Range", "bytes */$total")
                    .end()
            }
            MediaRangeResult.Full -> {
                response.putHeader("Content-Length", total.toString())
                if (head) response.end() else response.sendFile(file.path)
            }
            is MediaRangeResult.Partial -> {
                val length = range.end - range.start + 1L
                response.setStatusCode(206)
                    .putHeader("Content-Range", "bytes ${range.start}-${range.end}/$total")
                    .putHeader("Content-Length", length.toString())
                if (head) response.end() else response.sendFile(file.path, range.start, length)
            }
        }
    }

    private fun sniffImageContentType(file: File): String? {
        val head = ByteArray(12)
        val count = try {
            file.inputStream().use { it.read(head) }
        } catch (_: Exception) {
            -1
        }
        if (count >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        if (count >= 8 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte() &&
            head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (count >= 6 && head[0] == 0x47.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte()) {
            return "image/gif"
        }
        if (count >= 12 && head[0] == 0x52.toByte() && head[1] == 0x49.toByte() &&
            head[8] == 0x57.toByte() && head[9] == 0x45.toByte() &&
            head[10] == 0x42.toByte() && head[11] == 0x50.toByte()
        ) {
            return "image/webp"
        }
        return when (file.extension.lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "bmp" -> "image/bmp"
            else -> null
        }
    }

    /**
     * 把异常翻译成用户能读的一句话。
     *
     * 这里是**所有接口所有未捕获异常**的出口，原来一律 `error.toString()`，
     * 用户看到的是
     *     java.net.ConnectException: Failed to connect to /1.2.3.4:80
     *     java.lang.NullPointerException: null cannot be cast to …
     * —— 既不知道发生了什么，也不知道能不能重试。
     *
     * 判据里「失败」那一条要求回答三件事：什么失败了、能不能重试、入口在哪。
     * 原始异常只在日志里保留（logger.error 已经把完整栈打下去了）。
     */
    private fun humanError(error: Throwable): String {
        val e = error
        return when (e) {
            is java.net.UnknownHostException ->
                "找不到对方网站（域名解析失败）。可以点重试，或换一个书源"
            is java.net.ConnectException ->
                "连不上对方网站。可以点重试，或换一个书源"
            is java.net.SocketTimeoutException, is java.util.concurrent.TimeoutException ->
                "对方网站响应太慢，超时了。可以点重试，或换一个书源"
            is java.net.SocketException ->
                "连接被对方断开了。可以点重试"
            is javax.net.ssl.SSLException ->
                "HTTPS 证书校验失败，这个源暂时用不了"
            is java.io.IOException ->
                "读取数据时出错了。可以点重试"
            is NoSuchElementException, is IndexOutOfBoundsException ->
                "要的数据不在这里（可能是书源规则变了）"
            /*
             * 数据文件本身坏了（JSON 解不开）。
             *
             * 这种情况**重试是没用的** —— 原来它会落到兜底分支说「可以点重试」，
             * 用户会一直点，一辈子点不好。
             *
             * 实测：把 bookshelf.json 写成非法 JSON 之后，getBookshelf 返回
             * 「服务器处理这个请求时出错了（DecodeException）。可以点重试」，
             * 而书架上 168 本书全部打不开 —— 用户完全不知道该怎么办。
             *
             * 同目录下其实有 saveStorage 留下的 .backup.json（实测存在且完整），
             * 那是恢复的入口，必须告诉他。
             */
            is io.vertx.core.json.DecodeException, is com.fasterxml.jackson.core.JsonParseException ->
                "本地数据文件损坏了，重试不会好。可以先用同目录下的 .backup.json 恢复，" +
                    "或者用对应的「恢复默认」按钮重置这一项"
            is IllegalArgumentException, is IllegalStateException -> {
                // 这两类常被业务代码用来表达「参数不对」——message 通常就是人话
                val m = e.message?.takeIf { it.isNotBlank() && !it.startsWith("java.") }
                m ?: "请求参数不对，可以检查后重试"
            }
            is NullPointerException ->
                "服务器处理这个请求时碰到了一个空值（数据不完整）"
            is AssertionError ->
                "数据不完整，这一步做不了"
            else -> {
                /*
                 * 兜底之前，先看异常自己有没有带一句人话。
                 *
                 * getStorage / saveStorage 抛的是
                 *   Exception("读取文件失败: /storage/data/users.json（用户数据被篡改，请联系开发者修复）")
                 * —— **message 本来就是写给人看的**。
                 *
                 * 但兜底分支把它整个丢掉，只输出异常类名，于是用户看到
                 *   「服务器处理这个请求时出错了（Exception）。可以点重试」
                 * 既不知道是哪个文件，也不知道为什么，重试也没用。
                 *
                 * 判据「失败」要求回答三件事：什么失败了、为什么、怎么重试。
                 * 这一条原来三件事只答了半件。
                 *
                 * 判断「是不是人话」用了三条：
                 *   - 非空
                 *   - 不以 java. / kotlin. 开头（那是类名堆栈，不是给人看的）
                 *   - 不等于异常类名本身
                 *   - 含非 ASCII 字符（本项目的中文提示都满足，英文技术信息不满足）
                 */
                val m = e.message?.trim()
                val humanLike = !m.isNullOrEmpty() &&
                    !m.startsWith("java.") &&
                    !m.startsWith("kotlin.") &&
                    m != e.javaClass.simpleName &&
                    m.any { it.code > 127 }
                if (humanLike) {
                    m!!
                } else {
                    val cls = e.javaClass.simpleName
                    "服务器处理这个请求时出错了（$cls）。可以点重试"
                }
            }
        }
    }

    override fun onHandlerError(ctx: RoutingContext, error: Exception) {
        val returnData = ReturnData()
        if (isMalformedRequestBody(ctx, error)) {
            /*
             * 请求体解析失败和本地数据文件损坏都会抛 DecodeException，但处理方式完全不同：
             * 前者是客户端参数错误，重试无意义，也不能把原始请求体（可能含口令）写进日志；
             * 后者才需要提醒用户从 .backup.json 恢复。
             */
            logger.info(
                "请求 JSON 参数错误: {} {}",
                ctx.request().method(),
                ctx.request().path()
            )
            if (!ctx.response().headWritten()) {
                ctx.success(returnData.setErrorMsg("参数错误"))
            } else {
                ctx.response().end("参数错误")
            }
            return
        }
        logger.error("onHandlerError: ", error)
        val human = humanError(error)
        if (!ctx.response().headWritten()) {
            ctx.success(returnData.setErrorMsg(human))
        } else {
            ctx.response().end(human)
        }
    }

    private fun isMalformedRequestBody(context: RoutingContext, error: Throwable): Boolean {
        val method = context.request().method()
        val contentType = context.request().getHeader("Content-Type").orEmpty()
        val rawBody = context.body()?.asString()?.trim().orEmpty()
        if ((method == HttpMethod.POST ||
                method == HttpMethod.PUT ||
                method == HttpMethod.PATCH) &&
            contentType.contains("application/json", ignoreCase = true) &&
            (rawBody.isEmpty() || rawBody.equals("null", ignoreCase = true))
        ) {
            return true
        }
        val seen = HashSet<Throwable>()
        var current: Throwable? = error
        while (current != null && seen.add(current)) {
            if (current.stackTrace.any { frame ->
                    frame.className == "io.vertx.ext.web.RoutingContext" &&
                        (frame.methodName == "getBodyAsJson" ||
                            frame.methodName == "getBodyAsJsonArray")
                }
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private suspend fun getSystemInfo(context: RoutingContext): ReturnData {
        val returnData = ReturnData()
        val systemFont = System.getProperty("reader.system.fonts")
        val freeMemory = "" + Runtime.getRuntime().freeMemory() / 1024 / 1024 + 'M'
        val totalMemory = "" + Runtime.getRuntime().totalMemory() / 1024 / 1024 + 'M'
        val maxMemory = "" + Runtime.getRuntime().maxMemory() / 1024 / 1024 + 'M'
        val userController = UserController(coroutineContext)
        var dayLoginUser = 0
        var sevenDayLoginUser = 0
        var monthLoginUser = 0
        var keepUser = 0
        var dayRegisterUser = 0
        var sevenDayRegisterUser = 0
        var monthRegisterUser = 0
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        calendar.timeInMillis
        userController.forEachUser { user ->
            if (user.last_login_at >= System.currentTimeMillis() - 86400000L) {
                dayLoginUser++
            }
            if (user.last_login_at >= System.currentTimeMillis() - 604800000L) {
                sevenDayLoginUser++
            }
            if (user.last_login_at >= calendar.timeInMillis) {
                monthLoginUser++
            }
            if (user.created_at >= System.currentTimeMillis() - 86400000L) {
                dayRegisterUser++
            }
            if (user.created_at >= System.currentTimeMillis() - 604800000L) {
                sevenDayRegisterUser++
            }
            if (user.created_at >= calendar.timeInMillis) {
                monthRegisterUser++
            }
            if (user.last_login_at >= user.created_at + 604800000L &&
                user.last_login_at >= System.currentTimeMillis() - 604800000L
            ) {
                keepUser++
            }
            false
        }
        return returnData.setData(
            mapOf(
                "fonts" to systemFont,
                "freeMemory" to freeMemory,
                "totalMemory" to totalMemory,
                "maxMemory" to maxMemory,
                "dayRegisterUser" to dayRegisterUser,
                "dayLoginUser" to dayLoginUser,
                "sevenDayRegisterUser" to sevenDayRegisterUser,
                "sevenDayLoginUser" to sevenDayLoginUser,
                "monthRegisterUser" to monthRegisterUser,
                "monthLoginUser" to monthLoginUser,
                "keepUser" to keepUser
            )
        )
    }

    @Scheduled(cron = "\${reader.app.shelfUpdateCron:0 0/10 * * * ?}")
    fun shelfUpdateJob() {
        if (!LicenseService.policy().feature("autoShelfUpdate")) {
            return
        }
        if (appConfig.shelfUpdateInteval <= 0) {
            return
        }
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val munite = now.get(Calendar.MINUTE)
        val muniteFromToday = hour * 60 + munite
        if (muniteFromToday % appConfig.shelfUpdateInteval != 0) {
            return
        }
        MDC.put("traceId", getTraceId())
        launch(MDCContext() + Dispatchers.IO) {
            try {
                val bookController = BookController(coroutineContext)
                logger.info("开始检查书架书籍更新")
                bookController.getBookShelfBooks(true, "default")
                val userController = UserController(coroutineContext)
                userController.forEachUser { user ->
                    if (user.last_login_at >= System.currentTimeMillis() - 259200000L) {
                        bookController.getBookShelfBooks(true, user.username)
                    }
                    false
                }
                logger.info("书架书籍更新检查结束")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @Scheduled(cron = "\${reader.app.remoteBookSourceUpdateCron:0 0/10 * * * ?}")
    fun remoteBookSourceSubUpdateJob() {
        if (!SourceSubscriptionPolicy.scheduledUpdateEnabled(LicenseService.policy())) {
            return
        }
        if (appConfig.remoteBookSourceUpdateInterval <= 0) {
            return
        }
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val munite = now.get(Calendar.MINUTE)
        val muniteFromToday = hour * 60 + munite
        if (muniteFromToday % appConfig.remoteBookSourceUpdateInterval != 0) {
            return
        }
        MDC.put("traceId", getTraceId())
        launch(MDCContext() + Dispatchers.IO) {
            try {
                val bookSourceController = BookSourceController(coroutineContext)
                logger.info("开始检查远程书源更新")
                bookSourceController.updateRemoteSourceSub("default", null)
                val userController = UserController(coroutineContext)
                userController.forEachUser { user ->
                    if (user.last_login_at >= System.currentTimeMillis() - 259200000L) {
                        bookSourceController.updateRemoteSourceSub(user.username, user)
                    }
                    false
                }
                logger.info("远程书源更新检查结束")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @Scheduled(cron = "0 59 23 * * ?")
    fun clearUser() {
        if (appConfig.autoClearInactiveUser <= 0 || !appConfig.secure) {
            return
        }
        MDC.put("traceId", getTraceId())
        launch(MDCContext() + Dispatchers.IO) {
            try {
                logger.info("开始清理 {} 天未登录用户", appConfig.autoClearInactiveUser)
                val userController = UserController(coroutineContext)
                userController.clearInactiveUsers(appConfig.autoClearInactiveUser)
                logger.info("不活跃用户自动清理结束")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @Scheduled(cron = "\${reader.app.autoBackupCron:0 50 23 * * ?}")
    fun autoBackup() {
        if (!LicenseService.policy().feature("autoBackup")) {
            return
        }
        if (!appConfig.autoBackupUserData) {
            return
        }
        MDC.put("traceId", getTraceId())
        launch(MDCContext() + Dispatchers.IO) {
            try {
                val bookController = BookController(coroutineContext)
                logger.info("开始备份用户数据")
                bookController.saveToWebdav("default")
                val userController = UserController(coroutineContext)
                userController.forEachUser { user ->
                    if (user.last_login_at >= System.currentTimeMillis() - 259200000L) {
                        bookController.saveToWebdav(user.username)
                    }
                    false
                }
                logger.info("备份用户数据结束")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @Scheduled(cron = "0 0 2 * * ?")
    fun autoGC() {
        System.gc()
    }
}

private fun isHttpsRequest(context: RoutingContext): Boolean =
    WebviewOriginPolicy.transportIsSecure(
        isSsl = context.request().isSSL,
        remoteIp = context.request().remoteAddress()?.host()
    ) { name -> context.request().getHeader(name) }
