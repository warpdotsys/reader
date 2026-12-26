package com.htmake.reader.api

import com.htmake.reader.license.LicenseService
import com.htmake.reader.utils.RemoteWebview
import io.vertx.core.Vertx
import io.vertx.core.http.HttpClient
import io.vertx.core.http.HttpClientOptions
import io.vertx.core.http.ServerWebSocket
import io.vertx.core.http.WebSocket
import io.vertx.core.http.WebSocketConnectOptions
import mu.KotlinLogging
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 浏览器直通的 WebSocket 转发。
 *
 * 为什么需要：渲染服务（webview）在容器网络里监听 8050，宿主机和用户浏览器都
 * 访问不到；前端若直连 ws://host:8050/live，部署后必然连不上。
 * 由主服务在 /api/webview/live 做一次双向管道，前端只连同源地址。
 *
 * 为什么挂在这里而不是 Router 里：
 * RestVerticle 注册了全局 BodyHandler，它会消费请求体，之后在 Router 里调
 * request().toWebSocket() 会抛异常。放在 HttpServer 的 webSocketHandler 上，
 * 请求还没进 Router，能正常升级。
 *
 * 协议透明：客户端发什么、webview 回什么，两边原样转发。
 * 服务端不解析也不改内容——直通的意义就是让用户看到「真实的那个浏览器」。
 */
object WebviewLiveProxy {

    private val logger = KotlinLogging.logger { }

    /** 这个路径由 webSocketHandler 拦下，不进 Router */
    const val PATH = "/api/webview/live"

    private data class Backend(val host: String, val port: Int, val secure: Boolean)

    /**
     * 处理一次来自浏览器的升级请求
     *
     * @param vertx 用来建 HTTP 客户端
     * @param local 已经升级好的、面向浏览器的那一端
     */
    fun handleUpgrade(vertx: Vertx, local: ServerWebSocket) {
        val host = local.host()
        val policy = LicenseService.policy(host)
        if (!policy.feature("remoteWebview")) {
            runCatching { local.reject(403) }
            return
        }
        if (!WebviewIngressPolicy.ipAllowed(policy, local.remoteAddress())) {
            logger.debug { "WebView 客户端 IP 校验失败，拒绝直通请求" }
            runCatching { local.reject(403) }
            return
        }
        val origin = local.headers().get("Origin")
        val secureTransport = WebviewOriginPolicy.transportIsSecure(
            isSsl = local.isSsl(),
            remoteIp = local.remoteAddress()?.host()
        ) { name ->
            local.headers().get(name)
        }
        if (!WebviewIngressPolicy.transportAllowed(policy, secureTransport)) {
            logger.debug { "WebView 握手不满足许可证 HTTPS 要求" }
            runCatching { local.reject(403) }
            return
        }
        if (!WebviewOriginPolicy.isAllowed(origin, host, secureTransport, policy.allowedOrigins)) {
            logger.debug { "WebView Origin 校验失败，拒绝直通请求" }
            runCatching { local.reject(403) }
            return
        }
        val base = RemoteWebview.remoteWebviewApi
        if (base.isNullOrEmpty()) {
            logger.debug { "渲染服务未配置，拒绝直通请求" }
            runCatching { local.reject(503) }
            return
        }

        val backend = try {
            parseBackend(base)
        } catch (e: Exception) {
            logger.warn(e) { "渲染服务地址无法解析: $base" }
            runCatching { local.reject(503) }
            return
        }

        // 把浏览器的查询参数原样带到 webview
        val query = try {
            URI("http://x" + local.uri()).rawQuery ?: ""
        } catch (e: Exception) {
            ""
        }
        val path = "/live" + if (query.isEmpty()) "" else "?$query"

        val client: HttpClient = vertx.createHttpClient(
            HttpClientOptions()
                .setSsl(backend.secure)
                .setTrustAll(true)
                .setVerifyHost(false)
        )

        val opts = WebSocketConnectOptions()
            .setHost(backend.host)
            .setPort(backend.port)
            .setURI(path)
            .setSsl(backend.secure)

        // 浏览器侧握手已经完成，但渲染服务侧的握手仍可能进行中。先暂停读取，
        // 让 Vert.x 在连接建立前对首帧做背压缓冲；pipe 挂好处理器后再恢复。
        // 否则浏览器在 WebSocket.open 后立刻发送的首帧会因为此刻还没有 message
        // handler 而丢失。
        val localClosed = AtomicBoolean(false)
        local.closeHandler {
            localClosed.set(true)
            client.close()
        }
        local.pause()
        client.webSocket(opts).onComplete { ar ->
            if (ar.succeeded()) {
                val remote = ar.result()
                if (localClosed.get()) {
                    runCatching { remote.close() }
                    client.close()
                    return@onComplete
                }
                pipe(local, remote, client)
                local.resume()
            } else {
                logger.warn(ar.cause()) { "连渲染服务失败: ${backend.host}:${backend.port}$path" }
                runCatching { local.reject(502) }
                client.close()
            }
        }
    }

    /** 浏览器 ↔ 远端，双向原样转发 */
    private fun pipe(local: ServerWebSocket, remote: WebSocket, client: HttpClient) {
        // 浏览器 → 远端
        local.binaryMessageHandler { buf -> remote.writeBinaryMessage(buf) }
        local.textMessageHandler { txt -> remote.writeTextMessage(txt) }

        // 远端 → 浏览器
        remote.binaryMessageHandler { buf -> local.writeBinaryMessage(buf) }
        remote.textMessageHandler { txt -> local.writeTextMessage(txt) }

        // 任一端关闭，另一端跟着关，并释放 HTTP 客户端
        local.closeHandler {
            runCatching { remote.close() }
            client.close()
        }
        remote.closeHandler {
            runCatching { local.close() }
            client.close()
        }

        local.exceptionHandler { e ->
            logger.debug(e) { "浏览器端连接异常" }
            runCatching { remote.close() }
            client.close()
        }
        remote.exceptionHandler { e ->
            logger.debug(e) { "渲染服务连接异常" }
            runCatching { local.close() }
            client.close()
        }
    }

    /**
     * 从 http://readerwebview:8050 这类地址里拆出 host / port / 是否 TLS
     */
    private fun parseBackend(base: String): Backend {
        val normalized = if (base.contains("://")) base else "http://$base"
        val uri = URI(normalized)
        val secure = uri.scheme?.equals("https", true) == true || uri.scheme?.equals("wss", true) == true
        val host = uri.host ?: throw IllegalArgumentException("缺少 host")
        val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
        return Backend(host, port, secure)
    }
}
