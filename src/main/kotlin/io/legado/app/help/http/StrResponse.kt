package io.legado.app.help.http

import okhttp3.Headers
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class StrResponse {

    var raw: Response
        private set

    var body: String? = null
        private set

    var errorBody: ResponseBody? = null
        private set

    /**
     * 最近一次请求的耗时毫秒数；调试/测试失败时写入负数错误分类：
     * -1 总超时、-2 读取/套接字超时、-3 域名解析失败、-4 连接被拒绝、
     * -5 Socket 异常、-6 SSL/TLS 异常、-7 其他错误。
     */
    var callTime: Int = 0
        private set

    constructor(rawResponse: Response, body: String?) {
        this.raw = rawResponse
        this.body = body
    }

    constructor(url: String, body: String?) {
        this.raw = Response.Builder()
            .code(200)
            .message("OK")
            .protocol(Protocol.HTTP_1_1)
            .request(Request.Builder().url(url).build())
            .build()
        this.body = body
    }

    constructor(rawResponse: Response, errorBody: ResponseBody?) {
        this.raw = rawResponse
        this.errorBody = errorBody
    }

    fun raw(): Response {
        return raw
    }

    fun url(): String {
        raw.networkResponse?.let {
            return it.request.url.toString()
        }
        return raw.request.url.toString()
    }

    fun getUrl(): String {
        return url()
    }

    fun body(): String? {
        return body
    }

    fun code(): Int {
        return raw.code
    }

    fun message(): String {
        return raw.message
    }

    fun headers(): Headers {
        return raw.headers
    }

    fun isSuccessful(): Boolean {
        return raw.isSuccessful
    }

    fun errorBody(): ResponseBody? {
        return errorBody
    }

    override fun toString(): String {
        return raw.toString()
    }

    fun putCallTime(callTime: Int) {
        this.callTime = callTime
    }

    fun callTime(): Int = callTime

    companion object {
        const val ERROR_TIMEOUT = -1
        const val ERROR_SOCKET_TIMEOUT = -2
        const val ERROR_UNKNOWN_HOST = -3
        const val ERROR_CONNECT = -4
        const val ERROR_SOCKET = -5
        const val ERROR_SSL = -6
        const val ERROR_OTHER = -7

        /**
         * 与 legado-E 的 isTest 分支保持同一分类优先级。
         * SocketTimeout/Connect 都是更宽父类的子类，必须先判断。
         */
        internal fun classifyFailure(error: Throwable): Int = when (error) {
            is SocketTimeoutException -> ERROR_SOCKET_TIMEOUT
            is UnknownHostException -> ERROR_UNKNOWN_HOST
            is ConnectException -> ERROR_CONNECT
            is SocketException -> ERROR_SOCKET
            is SSLException -> ERROR_SSL
            is InterruptedIOException -> {
                if (error.message?.contains("timeout", ignoreCase = true) == true) {
                    ERROR_TIMEOUT
                } else {
                    ERROR_OTHER
                }
            }
            else -> ERROR_OTHER
        }
    }
}
