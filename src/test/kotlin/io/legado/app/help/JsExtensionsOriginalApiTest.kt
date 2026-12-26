package io.legado.app.help

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsExtensionsOriginalApiTest {

    /**
     * 从原版 reader-pro-3.2.14.jar 的 JsExtensions.class 逐方法提取。
     * 三个 Kotlin 属性访问器不计入书源 API；其余 66 个业务签名折成 58 个唯一名字。
     */
    private val originalSignatures = setOf(
        "ajax/1",
        "ajaxAll/1",
        "connect/1",
        "connect/2",
        "webView/3",
        "importScript/1",
        "cacheFile/1",
        "cacheFile/2",
        "getCookie/2",
        "downloadFile/2",
        "get/2",
        "head/2",
        "post/3",
        "base64Decode/1",
        "base64Decode/2",
        "base64DecodeToByteArray/1",
        "base64DecodeToByteArray/2",
        "base64Encode/1",
        "base64Encode/2",
        "md5Encode/1",
        "md5Encode16/1",
        "timeFormatUTC/3",
        "timeFormat/1",
        "utf8ToGbk/1",
        "encodeURI/1",
        "encodeURI/2",
        "htmlFormat/1",
        "getFile/1",
        "readFile/1",
        "readTxtFile/1",
        "readTxtFile/2",
        "deleteFile/1",
        "unzipFile/1",
        "getTxtInFolder/1",
        "getZipStringContent/2",
        "getZipStringContent/3",
        "getZipByteArrayContent/2",
        "queryBase64TTF/1",
        "queryTTF/1",
        "replaceFont/3",
        "toast/1",
        "longToast/1",
        "log/1",
        "logType/1",
        "randomUUID/0",
        "aesDecodeToByteArray/4",
        "aesDecodeToString/4",
        "aesBase64DecodeToByteArray/4",
        "aesBase64DecodeToString/4",
        "aesEncodeToByteArray/4",
        "aesEncodeToString/4",
        "aesEncodeToBase64ByteArray/4",
        "aesEncodeToBase64String/4",
        "androidId/0",
        "aesDecodeArgsBase64Str/5",
        "tripleDESDecodeStr/5",
        "tripleDESDecodeArgsBase64Str/5",
        "aesEncodeArgsBase64Str/5",
        "desDecodeToString/4",
        "desBase64DecodeToString/4",
        "desEncodeToString/4",
        "desEncodeToBase64String/4",
        "tripleDESEncodeBase64Str/5",
        "tripleDESEncodeArgsBase64Str/5",
        "digestHex/2",
        "digestBase64Str/2"
    )

    @Test
    fun `original js extension baseline contains 58 unique api names`() {
        val names = originalSignatures.map { it.substringBefore('/') }.toSet()
        assertEquals(58, names.size)
        assertEquals(66, originalSignatures.size)
    }

    @Test
    fun `current js extension preserves every original name arity and overload`() {
        val actual = JsExtensions::class.java.declaredMethods
            .map { "${it.name}/${it.parameterCount}" }
            .toSet()
        val missing = originalSignatures - actual
        assertTrue(missing.isEmpty(), "missing original JsExtensions APIs: $missing")
    }
}
