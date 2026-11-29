package com.htmake.reader.verticle

import com.htmake.reader.utils.error
import com.htmake.reader.utils.globalHandler
import com.htmake.reader.utils.success
import com.htmake.reader.utils.toDir
import com.htmake.reader.api.WebviewLiveProxy
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.Route
import io.vertx.ext.web.Router
import io.vertx.ext.web.RoutingContext
import io.vertx.ext.web.handler.BodyHandler
import io.vertx.ext.web.handler.LoggerFormat
import io.vertx.ext.web.handler.LoggerHandler
import io.vertx.ext.web.handler.SessionHandler
import io.vertx.ext.web.sstore.LocalSessionStore
import io.vertx.kotlin.coroutines.CoroutineVerticle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.slf4j.MDCContext
import mu.KLogger
import mu.KotlinLogging
import java.net.URLDecoder

private val logger: KLogger = KotlinLogging.logger { }

abstract class RestVerticle : CoroutineVerticle() {

    protected lateinit var router: Router

    open var port: Int = 8080

    override suspend fun start() {
        super.start()
        router = Router.router(vertx)
        val cookieName = "reader.session"
        router.route().globalHandler(
            SessionHandler.create(LocalSessionStore.create(vertx))
                .setSessionCookieName(cookieName)
                .setSessionTimeout(7L * 86400 * 1000)
                .setSessionCookiePath("/")
                /* 会话 cookie 的安全属性。原来一个都没设：
                   - 没有 HttpOnly → 页面里任何 JS（含第三方脚本、XSS）
                     都能 document.cookie 读到它
                   - 没有 SameSite → 跨站请求也会带上，CSRF 无门槛
                   Secure 不开：自建部署多半是 HTTP，开了会登不上；
                   要上 HTTPS 时把 setCookieSecureFlag 改成 true 即可。 */
                .setCookieHttpOnlyFlag(true)
                .setCookieSameSite(io.vertx.core.http.CookieSameSite.LAX)
        )
        /* 让会话 cookie 持久化（跨浏览器重启仍有效）。

           原来这段用的是 cookie.setMaxAge(172800000L) + setPath("/")，
           但读的是 it.getCookie()（请求 cookie），首次访问时为 null，
           所以第一条响应里的 cookie 是纯会话 cookie。
           现在 HttpOnly / SameSite 已经交给 SessionHandler 处理
           （第一次响应就带上），这里只负责补 maxAge，让 cookie 落盘。
           仍然只在第二次请求起生效 —— 这是 getCookie 语义决定的，
           没有 API 能在首次响应里改 SessionHandler 生成的 cookie。

           行为上和改造前一致，没有回退。 */
        router.route().globalHandler { it: RoutingContext ->
            it.addHeadersEndHandler { _ ->
                val cookie = it.getCookie(cookieName)
                if (cookie != null) {
                    cookie.setMaxAge(172800000L)
                    cookie.setPath("/")
                    /* 必须在这里也设一遍：修改请求 cookie 之后 Vert.x 会把
                       这个 Cookie 对象重新写进响应，只带它自己身上的属性 ——
                       不设的话，第二次响应里的 HttpOnly / SameSite 会丢。 */
                    cookie.setHttpOnly(true)
                    cookie.setSameSite(io.vertx.core.http.CookieSameSite.LAX)
                    if (it.request().isSSL) cookie.setSecure(true)
                }
            }
            it.next()
        }
        /* 两个基础安全头：
           - nosniff  防止浏览器把 .js 当别的类型执行（MIME 嗅探）
           - SAMEORIGIN 防止别的站点用 iframe 嵌这个界面做点击劫持 */
        router.route().globalHandler { it: RoutingContext ->
            it.addHeadersEndHandler { _ ->
                val res = it.response()
                if (!res.headers().contains("X-Content-Type-Options")) {
                    res.putHeader("X-Content-Type-Options", "nosniff")
                }
                if (!res.headers().contains("X-Frame-Options")) {
                    res.putHeader("X-Frame-Options", "SAMEORIGIN")
                }
            }
            it.next()
        }
        router.route().globalHandler { it: RoutingContext ->
            it.addHeadersEndHandler { _ ->
                val origin = it.request().getHeader("Origin")
                if (origin != null && origin.isNotEmpty()) {
                    val res = it.response()
                    res.putHeader("Access-Control-Allow-Origin", origin)
                    res.putHeader("Access-Control-Allow-Credentials", "true")
                    res.putHeader("Access-Control-Allow-Methods", "GET, POST, PATCH, PUT, DELETE")
                    res.putHeader(
                        "Access-Control-Allow-Headers",
                        "Authorization, Content-Type, If-Match, If-Modified-Since, " +
                            "If-None-Match, If-Unmodified-Since, X-Requested-With"
                    )
                }
            }
            val origin = it.request().getHeader("Origin")
            if (origin != null && origin.isNotEmpty() &&
                it.request().method() == HttpMethod.OPTIONS
            ) {
                it.removeCookie(cookieName)
                it.success("")
                return@globalHandler
            }
            it.next()
        }
        router.route().globalHandler(BodyHandler.create())
        router.route().globalHandler(LoggerHandler.create(LoggerFormat.DEFAULT))
        router.route("/reader3/*").globalHandler { it: RoutingContext ->
            val rawMethod = it.request().method().name()
            logger.info(
                "{} {}",
                rawMethod,
                URLDecoder.decode(it.request().absoluteURI(), "UTF-8")
            )
            if (rawMethod != "PUT" && (it.fileUploads() == null || it.fileUploads().isEmpty()) &&
                it.bodyAsString != null && it.bodyAsString.length > 0 &&
                it.bodyAsString.length < 1000
            ) {
                logger.info("Request body: {}", it.bodyAsString)
            }
            it.next()
        }
        router.get("/health").globalHandler {
            it.success("ok!")
        }
        initRouter(router)
        router.route().last().failureHandler { ctx ->
            ctx.error(ctx.failure()!!)
        }
        val contextPath = contextPath
        val mainRouter = if (contextPath.length > 0) {
            val r = Router.router(vertx)
            r.mountSubRouter(contextPath.toDir(true), router)
            r
        } else {
            router
        }
        logger.info("port: {}", port)
        /* 开启响应压缩。实测未压缩时首屏要下载约 3.4MB：
           reader.js 1.3MB、main.js 231KB、几个播放器库（hls/flv/pear/webtorrent）
           加起来 1.26MB、CSS 合计 404KB。gzip 通常能压到 25-30%，
           首屏少下 2MB 以上 —— 对移动网络是实打实的差别。

           用 HttpServerOptions 在服务器层面开，而不是 CompressionHandler：
           后者在 vertx-web 4.5.13 里不在 io.vertx.ext.web.handler 包下
           （试过编译不过：Unresolved reference 'CompressionHandler'）。 */
        val httpServer = vertx.createHttpServer(
            io.vertx.core.http.HttpServerOptions()
                .setCompressionSupported(true)
        )
            .requestHandler(mainRouter)
            .exceptionHandler { error -> onException(error) }

        // 浏览器直通走 WebSocket。放在 router 之外是必须的：
        // 全局 BodyHandler 会消费请求体，导致 router 里的 toWebSocket 失败。
        httpServer.webSocketHandler { ws ->
            if (ws.path().startsWith("/api/webview/live")) {
                WebviewLiveProxy.handleUpgrade(vertx, ws)
            } else {
                runCatching { ws.reject() }
            }
        }

        httpServer
            .listen(port) { res ->
                if (res.succeeded()) {
                    logger.info("Server running at: http://localhost:{}", port)
                    logger.info("Web reader running at: http://localhost:{}", port)
                    println("ReaderApplication Started")
                    started()
                } else {
                    onStartError()
                }
            }
    }

    abstract suspend fun initRouter(router: Router)

    abstract val contextPath: String

    open fun onException(error: Throwable) {
        logger.error("vertx exception: {}", error)
    }

    open fun onStartError() {
    }

    open fun started() {
    }

    open fun onHandlerError(ctx: RoutingContext, error: Exception) {
        logger.error("Error: {}", error)
        ctx.error(error)
    }

    fun Route.coroutineHandler(fn: suspend (RoutingContext) -> Any?) {
        globalHandler { ctx ->
            var job: Job? = null
            ctx.request().connection().closeHandler {
                logger.info("客户端已断开链接，终止运行")
                job?.cancel()
            }
            job = launch(MDCContext() + Dispatchers.IO) {
                try {
                    ctx.success(fn(ctx))
                } catch (e: Exception) {
                    onHandlerError(ctx, e)
                }
            }
        }
    }

    fun Route.coroutineHandlerWithoutRes(fn: suspend (RoutingContext) -> Any?) {
        globalHandler { ctx ->
            var job: Job? = null
            ctx.request().connection().closeHandler {
                logger.info("客户端已断开链接，终止运行")
                job?.cancel()
            }
            job = launch(MDCContext() + Dispatchers.IO) {
                try {
                    fn(ctx)
                } catch (e: Exception) {
                    onHandlerError(ctx, e)
                }
            }
        }
    }
}
