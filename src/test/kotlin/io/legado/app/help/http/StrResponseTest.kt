package io.legado.app.help.http

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class StrResponseTest {

    @Test
    fun `failure classification follows legado-e error codes`() {
        assertEquals(
            StrResponse.ERROR_SOCKET_TIMEOUT,
            StrResponse.classifyFailure(SocketTimeoutException("read timed out"))
        )
        assertEquals(
            StrResponse.ERROR_UNKNOWN_HOST,
            StrResponse.classifyFailure(UnknownHostException("missing.example"))
        )
        assertEquals(
            StrResponse.ERROR_CONNECT,
            StrResponse.classifyFailure(ConnectException("Connection refused"))
        )
        assertEquals(
            StrResponse.ERROR_SOCKET,
            StrResponse.classifyFailure(SocketException("Connection reset"))
        )
        assertEquals(
            StrResponse.ERROR_SSL,
            StrResponse.classifyFailure(SSLHandshakeException("certificate failed"))
        )
        assertEquals(
            StrResponse.ERROR_TIMEOUT,
            StrResponse.classifyFailure(InterruptedIOException("request timeout"))
        )
        assertEquals(
            StrResponse.ERROR_OTHER,
            StrResponse.classifyFailure(InterruptedIOException("canceled"))
        )
        assertEquals(
            StrResponse.ERROR_OTHER,
            StrResponse.classifyFailure(IllegalStateException("unexpected"))
        )
    }

    @Test
    fun `call time is writable and readable through both accessors`() {
        val response = StrResponse("https://example.test/chapter", "body")

        assertEquals(0, response.callTime)
        response.putCallTime(321)

        assertEquals(321, response.callTime)
        assertEquals(321, response.callTime())
    }
}
