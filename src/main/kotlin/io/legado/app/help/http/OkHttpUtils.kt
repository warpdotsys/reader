package io.legado.app.help.http

import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.GSON
import io.legado.app.utils.Utf8BomUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext

interface RawResponseCookieRecorder {
    fun recordResponse(
        url: HttpUrl,
        requestMethod: String,
        responseCode: Int,
        location: String?,
        setCookieHeaders: List<String>
    )
}

private fun OkHttpClient.withCookieJar(cookieJar: CookieJar?): OkHttpClient {
    if (cookieJar == null) return this
    val builder = newBuilder().cookieJar(cookieJar)
    if (cookieJar is RawResponseCookieRecorder) {
        builder.addNetworkInterceptor(Interceptor { chain ->
            val response = chain.proceed(chain.request())
            cookieJar.recordResponse(
                response.request.url,
                response.request.method,
                response.code,
                response.header("Location"),
                response.headers("Set-Cookie")
            )
            response
        })
    }
    return builder.build()
}

suspend fun OkHttpClient.newCallResponse(
    retry: Int = 0,
    cookieJar: CookieJar? = null,
    builder: Request.Builder.() -> Unit
): Response {
    val client = withCookieJar(cookieJar)
    return withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
        builder.invoke(requestBuilder)
        val lastAttempt = retry.coerceAtLeast(0)
        var lastError: IOException? = null
        for (attempt in 0..lastAttempt) {
            val response = try {
                client.newCall(requestBuilder.build()).await()
            } catch (e: IOException) {
                lastError = e
                if (attempt == lastAttempt) throw e
                continue
            }
            if (response.isSuccessful || attempt == lastAttempt) {
                return@withContext response
            }
            // 重试前释放非最终响应体，避免 4xx/5xx 重试把连接池占满。
            response.close()
        }
        throw lastError ?: IOException("request failed")
    }
}

suspend fun OkHttpClient.newCallResponseBody(
    retry: Int = 0,
    cookieJar: CookieJar? = null,
    builder: Request.Builder.() -> Unit
): ResponseBody = newCallResponse(retry, cookieJar, builder).let {
    it.body ?: throw IOException(it.message)
}

suspend fun OkHttpClient.newCall(
    retry: Int = 0,
    cookieJar: CookieJar? = null,
    builder: Request.Builder.() -> Unit
): ResponseBody {
    return newCallResponse(retry, cookieJar, builder).body ?: throw IOException("response body is null")
}

suspend fun OkHttpClient.newCallStrResponse(
    retry: Int = 0,
    cookieJar: CookieJar? = null,
    builder: Request.Builder.() -> Unit
): StrResponse {
    val client = withCookieJar(cookieJar)
    val requestBuilder = Request.Builder()
    builder.invoke(requestBuilder)
    val lastAttempt = retry.coerceAtLeast(0)
    var lastError: IOException? = null
    for (attempt in 0..lastAttempt) {
        coroutineContext.ensureActive()
        try {
            val response = client.newCall(requestBuilder.build()).await()
            if (!response.isSuccessful && attempt != lastAttempt) {
                response.close()
                continue
            }
            val body = response.body?.text() ?: response.message
            return StrResponse(response, body)
        } catch (e: IOException) {
            lastError = e
            if (attempt == lastAttempt) throw e
        }
    }
    throw lastError ?: IOException("request failed")
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { block ->
    block.invokeOnCancellation {
        cancel()
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            block.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            block.resumeWith(Result.success(response))
        }
    })
}

fun ResponseBody.text(encode: String? = null): String {
    val responseBytes = Utf8BomUtils.removeUTF8BOM(bytes())
    var charsetName: String? = null
    charsetName = encode
    if (charsetName != null) {
        return String(responseBytes, Charset.forName(charsetName))
    }
    val contentType = contentType()
    if (contentType != null) {
        val charset = contentType.charset()
        if (charset != null) {
            return String(responseBytes, charset)
        }
    }
    charsetName = EncodingDetect.getHtmlEncode(responseBytes)
    return String(responseBytes, Charset.forName(charsetName))
}

fun Request.Builder.addHeaders(headers: Map<String, String>) {
    headers.forEach {
        addHeader(it.key, it.value)
    }
}

fun Request.Builder.get(
    url: String,
    queryMap: Map<String, String>,
    encoded: Boolean = false
) {
    get(url, queryMap.toList(), encoded)
}

fun Request.Builder.get(
    url: String,
    queryList: List<Pair<String, String>>,
    encoded: Boolean = false
) {
    val httpBuilder = url.toHttpUrl().newBuilder()
    queryList.forEach { (key, value) ->
        if (encoded) {
            httpBuilder.addEncodedQueryParameter(key, value)
        } else {
            httpBuilder.addQueryParameter(key, value)
        }
    }
    url(httpBuilder.build())
}

fun Request.Builder.postForm(form: Map<String, String>, encoded: Boolean = false) {
    postForm(form.toList(), encoded)
}

fun Request.Builder.postForm(form: List<Pair<String, String>>, encoded: Boolean = false) {
    val formBody = FormBody.Builder()
    form.forEach { (key, value) ->
        if (encoded) {
            formBody.addEncoded(key, value)
        } else {
            formBody.add(key, value)
        }
    }
    post(formBody.build())
}

fun Request.Builder.postMultipart(type: String?, form: Map<String, Any>) {
    val multipartBody = MultipartBody.Builder()
    type?.let {
        multipartBody.setType(it.toMediaType())
    }
    form.forEach {
        val value = it.value
        if (value is Map<*, *>) {
            val fileName = value["fileName"] as String
            val file = value["file"]
            val contentType = value["contentType"] as? String
            val mediaType = contentType?.toMediaType()
            val requestBody = when (file) {
                is File -> file.asRequestBody(mediaType)
                is ByteArray -> file.toRequestBody(mediaType)
                is String -> file.toRequestBody(mediaType)
                else -> GSON.toJson(file).toRequestBody(mediaType)
            }
            multipartBody.addFormDataPart(it.key, fileName, requestBody)
        } else {
            multipartBody.addFormDataPart(it.key, value.toString())
        }
    }
    post(multipartBody.build())
}

fun Request.Builder.postJson(json: String?) {
    json?.let {
        post(it.toRequestBody("application/json; charset=UTF-8".toMediaType()))
    }
}
