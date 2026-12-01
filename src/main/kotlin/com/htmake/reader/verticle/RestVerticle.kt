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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.slf4j.MDCContext
import mu.KLogger
import mu.KotlinLogging
import java.net.URLDecoder
import java.util.concurrent.Executors

private val logger: KLogger = KotlinLogging.logger { }

/**
 * API 请求处理专用的调度器。
 *
 * 原来所有 handler 都跑在 Dispatchers.IO 上，而 OkHttpUtils 里每个外呼
 * （书源请求、封面抓取等）也跑在同一个 Dispatchers.IO 上 —— 那个池默认
 * 只有 max(64, CPU) 个线程，且是**共享**的。
 *
 * 后果：一次全源搜索会同时在 IO 池里挂起几百个外呼协程，池被占满之后，
 * 后续每一个 API 请求的 launch(Dispatchers.IO) 就只能无限排队。实测表现是
 * 「静态文件仍返回 200，但 reader3 下所有接口全部超时；事件循环空闲、
 * 没有任何 BLOCKED 线程」—— 不是线程死锁，是调度器被同类任务饿死。
 *
 * 给 handler 单独一个池，外呼再猛也饿不到 API。
 */
private val apiDispatcher = Executors.newFixedThreadPool(
    /*
     * 16 个就够。handler 绝大部分时间都在挂起（等数据库、等文件、等网络），
     * 真正占着线程跑的只有解析和序列化那一小段。原来给 64，实测搜索三次之后
     * JVM 线程数从 75 涨到 279、回落到 160 —— 其中 64 个就是这个池子常驻的，
     * 白白占着栈内存。降到 16 仍然能和外呼的 Dispatchers.IO 隔离，
     * 但常驻线程少 48 个。
     */
    16
) { runnable ->
    Thread(runnable, "api-handler").apply { isDaemon = true }
}.asCoroutineDispatcher()

/**
 * handler 专用 scope。
 *
 * 之前 handler 是 `launch(...)` 直接挂在 CoroutineVerticle 自己的 scope 上。
 * 结构化并发下，**任何一个子协程抛异常都会取消整个 scope** —— 搜索过程中
 * 只要有一个异常逃出来，verticle 的 scope 就被 cancel，此后所有
 * launch 都变成空操作：连接照样被接受、日志照样打印，但 handler 永远
 * 不会被调度（实测 64 个 handler 线程全部 idle 在 LinkedBlockingQueue.take）。
 *
 * 用 SupervisorJob 隔离：单个请求失败只影响它自己。
 */
private val apiScope = CoroutineScope(SupervisorJob() + apiDispatcher)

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
        /*
         * 访问日志自己写，不用 LoggerHandler.create(LoggerFormat.DEFAULT)。
         *
         * DEFAULT 格式打的是**完整 URI，包含 query string**，而这个项目所有接口
         * 的凭据都走 query：
         *     /reader3/getBookshelf?accessToken=transwarp:b0594a5a...
         *     /reader3/getUserList?accessToken=...&secureKey=**管理密码**
         * 于是每个请求都把 accessToken 明文写进日志，调用管理接口时把管理密码
         * 也写进去。日志会被 docker logs、备份、排障导出带走，等于凭据到处留副本。
         *
         * 这里改成只记 method + path（path() 天然不含 query）+ 状态码 + 耗时。
         */
        router.route().handler { ctx ->
            val startedAt = System.currentTimeMillis()
            val method = ctx.request().method().name()
            val path = ctx.request().path()
            ctx.response().endHandler {
                val cost = System.currentTimeMillis() - startedAt
                logger.info(
                    "{} {} {} {}ms",
                    method, path, ctx.response().statusCode, cost
                )
            }
            ctx.next()
        }
        router.route("/reader3/*").globalHandler { it: RoutingContext ->
            /*
             * 这里原来干了两件危险的事：
             *
             * 1) `URLDecoder.decode(request().absoluteURI())` —— absoluteURI 带
             *    query string，而这个项目所有接口的凭据都走 query：
             *        ?accessToken=transwarp:b0594a5a...
             *        ?accessToken=...&secureKey=**管理密码**
             *    等于每个请求都把凭据明文写进日志。
             *
             * 2) `logger.info("Request body: {}", it.bodyAsString)` —— 明文打印
             *    请求体，而登录和建用户传的就是 {"username":..., "password":...}。
             *    **密码直接落盘。**
             *
             * 日志会进 docker logs、备份、排障导出，凭据在里面留无数副本。
             * 现在这里什么都不记，访问日志由上面那段只记 method + path。
             */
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
            job = apiScope.launch(MDCContext()) {
                /*
                 * 必须接 Throwable。
                 *
                 * 原来只 catch (e: Exception) —— 控制器里抛的 Error
                 * （AssertionError / StackOverflowError / LinkageError）会
                 * **一路逃出协程，客户端永远拿不到响应**，只能等到自己超时。
                 * 对用户来说就是「点了一下，转圈转到天荒地老」。
                 *
                 * CancellationException 是正常取消信号，原样抛回。
                 */
                try {
                    ctx.success(fn(ctx))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onHandlerError(ctx, e as? Exception ?: RuntimeException(e))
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
            job = apiScope.launch(MDCContext()) {
                // 同上：只 catch Exception 接不住 Error，请求会永远得不到响应
                try {
                    fn(ctx)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onHandlerError(ctx, e as? Exception ?: RuntimeException(e))
                }
            }
        }
    }
}
