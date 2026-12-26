package com.htmake.reader.api

import com.htmake.reader.utils.RemoteWebview
import io.vertx.core.Vertx
import io.vertx.core.http.WebSocket
import io.vertx.core.http.WebSocketConnectOptions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WebviewLiveProxyTest {

    @Test
    fun `same origin browser can reach the configured webview service`() {
        withProxy { proxyPort, upstreamHits ->
            val client = Vertx.vertx()
            val httpClient = client.createHttpClient()
            try {
                val socket = connect(
                    httpClient,
                    proxyPort,
                    "http://127.0.0.1:$proxyPort"
                )
                try {
                    assertEquals("echo:hello", roundTrip(socket, "hello"))
                    assertEquals(1, upstreamHits.get())
                } finally {
                    socket.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS)
                }
            } finally {
                httpClient.close()
                closeVertx(client)
            }
        }
    }

    @Test
    fun `missing origin remains available to non browser clients`() {
        withProxy { proxyPort, upstreamHits ->
            val client = Vertx.vertx()
            val httpClient = client.createHttpClient()
            try {
                val socket = connect(httpClient, proxyPort, origin = null)
                try {
                    assertEquals("echo:native", roundTrip(socket, "native"))
                    assertEquals(1, upstreamHits.get())
                } finally {
                    socket.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS)
                }
            } finally {
                httpClient.close()
                closeVertx(client)
            }
        }
    }

    @Test
    fun `cross origin browser is rejected before opening the upstream socket`() {
        withProxy { proxyPort, upstreamHits ->
            val client = Vertx.vertx()
            val httpClient = client.createHttpClient()
            try {
                val options = options(proxyPort, "https://attacker.example")
                val future = httpClient
                    .webSocket(options)
                    .toCompletionStage()
                    .toCompletableFuture()
                assertThrows(ExecutionException::class.java) {
                    future.get(5, TimeUnit.SECONDS)
                }
                assertEquals(0, upstreamHits.get())
            } finally {
                httpClient.close()
                closeVertx(client)
            }
        }
    }

    @Test
    fun `closing the browser during upstream handshake cancels the pending connection`() {
        val vertx = Vertx.vertx()
        val httpClient = vertx.createHttpClient()
        val blackhole = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val accepted = CompletableFuture<java.net.Socket>()
        val acceptor = Thread {
            runCatching { accepted.complete(blackhole.accept()) }
        }.apply {
            isDaemon = true
            start()
        }
        val previousApi = RemoteWebview.remoteWebviewApi
        var proxyPort = -1
        try {
            RemoteWebview.setRemoteApi("http://127.0.0.1:${blackhole.localPort}")
            val proxy = vertx.createHttpServer().webSocketHandler { socket ->
                if (socket.path() == WebviewLiveProxy.PATH) {
                    WebviewLiveProxy.handleUpgrade(vertx, socket)
                } else {
                    socket.reject(404)
                }
            }
            proxyPort = await(proxy.listen(0, "127.0.0.1")).actualPort()

            val browser = await(
                httpClient.webSocket(
                    WebSocketConnectOptions()
                        .setHost("127.0.0.1")
                        .setPort(proxyPort)
                        .setURI(WebviewLiveProxy.PATH)
                        .addHeader("Origin", "http://127.0.0.1:$proxyPort")
                )
            )
            val upstreamSocket = accepted.get(5, TimeUnit.SECONDS)
            browser.close()

            try {
                upstreamSocket.soTimeout = 5000
                val input = upstreamSocket.getInputStream()
                val buffer = ByteArray(1024)
                var eof = false
                while (!eof) {
                    eof = input.read(buffer) == -1
                }
                assertTrue(eof)
            } finally {
                upstreamSocket.close()
            }
        } finally {
            blackhole.close()
            acceptor.join(1000)
            RemoteWebview.setRemoteApi(previousApi)
            httpClient.close()
            closeVertx(vertx)
        }
    }

    private fun withProxy(block: (proxyPort: Int, upstreamHits: AtomicInteger) -> Unit) {
        val vertx = Vertx.vertx()
        val upstreamHits = AtomicInteger()
        var upstreamPort = -1
        var proxyPort = -1
        val previousApi = RemoteWebview.remoteWebviewApi
        try {
            val upstream = vertx.createHttpServer().webSocketHandler { socket ->
                upstreamHits.incrementAndGet()
                socket.textMessageHandler { text ->
                    socket.writeTextMessage("echo:$text")
                }
            }
            upstreamPort = await(upstream.listen(0, "127.0.0.1")).actualPort()
            RemoteWebview.setRemoteApi("http://127.0.0.1:$upstreamPort")

            val proxy = vertx.createHttpServer().webSocketHandler { socket ->
                if (socket.path() == WebviewLiveProxy.PATH) {
                    WebviewLiveProxy.handleUpgrade(vertx, socket)
                } else {
                    socket.reject(404)
                }
            }
            proxyPort = await(proxy.listen(0, "127.0.0.1")).actualPort()
            block(proxyPort, upstreamHits)
            closeServer(proxy)
            closeServer(upstream)
        } finally {
            RemoteWebview.setRemoteApi(previousApi)
            closeVertx(vertx)
        }
    }

    private fun connect(
        client: io.vertx.core.http.HttpClient,
        proxyPort: Int,
        origin: String?
    ): WebSocket = await(client.webSocket(options(proxyPort, origin)))

    private fun options(proxyPort: Int, origin: String?): WebSocketConnectOptions {
        val options = WebSocketConnectOptions()
            .setHost("127.0.0.1")
            .setPort(proxyPort)
            .setURI(WebviewLiveProxy.PATH)
        if (origin != null) {
            options.addHeader("Origin", origin)
        }
        return options
    }

    private fun roundTrip(socket: WebSocket, message: String): String {
        val received = CompletableFuture<String>()
        socket.textMessageHandler { received.complete(it) }
        socket.writeTextMessage(message)
        return received.get(5, TimeUnit.SECONDS)
    }

    private fun <T> await(future: io.vertx.core.Future<T>): T =
        future.toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS)

    private fun closeServer(server: io.vertx.core.http.HttpServer) {
        server.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS)
    }

    private fun closeVertx(vertx: Vertx) {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS)
    }
}
