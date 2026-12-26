package io.legado.app.help

import io.legado.app.data.entities.BaseSource
import io.legado.app.model.DebugLog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsExtensionsCryptoTest {

    private val extensions = object : JsExtensions {
        override val source: BaseSource? = null
        override val userNameSpace: String = "crypto-test"
        override val logger: DebugLog? = null
    }

    private fun eval(script: String): Any? =
        SafeScriptEngine.eval(script, mapOf("java" to extensions))

    @Test
    fun `base64 supports utf8 roundtrip flags and byte arrays`() {
        assertEquals("aGVsbG8g5LiW55WM", eval("java.base64Encode('hello 世界')"))
        assertEquals("hello 世界", eval("java.base64Decode('aGVsbG8g5LiW55WM')"))
        assertEquals("Pz8\n", eval("java.base64Encode('??', 1)"))
        assertEquals("Pz8", eval("java.base64Encode('??', 3)"))
        assertEquals(2, eval("var bytes = java.base64DecodeToByteArray('aGk='); bytes.length"))
        assertEquals(104.0, eval("var bytes = java.base64DecodeToByteArray('aGk='); bytes[0] + 0"))
        assertNull(eval("java.base64DecodeToByteArray('  ')"))
        assertFalse(
            SafeScriptEngine.evalDetailed(
                "java.base64DecodeToByteArray('aGk=').getClass()",
                mapOf("java" to extensions)
            ).isSuccess
        )
    }

    @Test
    fun `md5 and digest helpers match known vectors`() {
        assertEquals(
            "900150983cd24fb0d6963f7d28e17f72",
            eval("java.md5Encode('abc')")
        )
        assertEquals("3cd24fb0d6963f7d", eval("java.md5Encode16('abc')"))
        assertEquals(
            "900150983cd24fb0d6963f7d28e17f72",
            eval("java.digestHex('abc', 'MD5')")
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            eval("java.digestHex('abc', 'SHA-256')")
        )
        assertEquals(
            "kAFQmDzST7DWlj99KOF/cg==",
            eval("java.digestBase64Str('abc', 'MD5')")
        )
        assertEquals(
            "caught",
            eval("try { java.digestHex('abc', 'NOT-A-DIGEST'); } catch (e) { 'caught' }")
        )
    }

    @Test
    fun `aes cbc helpers match a fixed vector and rejects bad parameters`() {
        val encoded = "h/sGFH82b1YLB+GNyLDP3A=="
        assertEquals(
            encoded,
            eval(
                "java.aesEncodeToBase64String(" +
                    "'reader','0123456789abcdef','AES/CBC/PKCS5Padding','abcdef0123456789')"
            )
        )
        assertEquals(
            "reader",
            eval(
                "java.aesBase64DecodeToString(" +
                    "'$encoded','0123456789abcdef','AES/CBC/PKCS5Padding','abcdef0123456789')"
            )
        )
        assertEquals(
            encoded,
            eval(
                "java.aesEncodeArgsBase64Str(" +
                    "'reader','MDEyMzQ1Njc4OWFiY2RlZg==','CBC','PKCS5Padding'," +
                    "'YWJjZGVmMDEyMzQ1Njc4OQ==')"
            )
        )
        assertEquals(
            "reader",
            eval(
                "java.aesDecodeArgsBase64Str(" +
                    "'$encoded','MDEyMzQ1Njc4OWFiY2RlZg==','CBC','PKCS5Padding'," +
                    "'YWJjZGVmMDEyMzQ1Njc4OQ==')"
            )
        )
        assertNull(
            eval(
                "java.aesEncodeToBase64String(" +
                    "'reader','short','AES/CBC/PKCS5Padding','abcdef0123456789')"
            )
        )
        assertEquals(
            "caught",
            eval(
                "try { java.aesDecodeArgsBase64Str(" +
                    "'not-base64','MDEyMzQ1Njc4OWFiY2RlZg==','CBC','PKCS5Padding'," +
                    "'YWJjZGVmMDEyMzQ1Njc4OQ=='); } catch (e) { 'caught' }"
            )
        )
    }

    @Test
    fun `des and triple des helpers match fixed vectors`() {
        assertEquals(
            "YyqCIAO4wyY=",
            eval(
                "java.desEncodeToBase64String(" +
                    "'reader','12345678','DES/CBC/PKCS5Padding','abcdefgh')"
            )
        )
        assertEquals(
            "reader",
            eval(
                "java.desBase64DecodeToString(" +
                    "'YyqCIAO4wyY=','12345678','DES/CBC/PKCS5Padding','abcdefgh')"
            )
        )
        assertEquals(
            "7UbMVEZoKOk=",
            eval(
                "java.tripleDESEncodeBase64Str(" +
                    "'reader','0123456789abcdef01234567','CBC','PKCS5Padding','abcdefgh')"
            )
        )
        assertEquals(
            "reader",
            eval(
                "java.tripleDESDecodeStr(" +
                    "'7UbMVEZoKOk=','0123456789abcdef01234567','CBC','PKCS5Padding','abcdefgh')"
            )
        )
        assertEquals(
            "7UbMVEZoKOk=",
            eval(
                "java.tripleDESEncodeArgsBase64Str(" +
                    "'reader','MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3','CBC'," +
                    "'PKCS5Padding','YWJjZGVmZ2g=')"
            )
        )
        assertEquals(
            "reader",
            eval(
                "java.tripleDESDecodeArgsBase64Str(" +
                    "'7UbMVEZoKOk=','MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3','CBC'," +
                    "'PKCS5Padding','YWJjZGVmZ2g=')"
            )
        )
    }

    @Test
    fun `time uuid and uri helpers stay compatible inside the sandbox`() {
        assertEquals(
            "1970-01-01 00:00:00",
            eval("java.timeFormatUTC(0, 'yyyy-MM-dd HH:mm:ss', 0)")
        )
        assertEquals(
            "1970-01-01 08:00",
            eval("java.timeFormatUTC(0, 'yyyy-MM-dd HH:mm', 8 * 60 * 60 * 1000)")
        )
        assertTrue(
            eval("java.timeFormat(0)") is String &&
                Regex("^\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}$")
                    .matches(eval("java.timeFormat(0)") as String)
        )
        assertEquals(true, eval("var u = java.randomUUID(); /^[0-9a-f-]{36}$/.test(u)"))
        assertEquals(true, eval("java.randomUUID() !== java.randomUUID()"))
        assertEquals("a+b%26c", eval("java.encodeURI('a b&c', 'UTF-8')"))
        assertEquals("", eval("java.encodeURI('a', 'NOT-A-CHARSET')"))
    }

    @Test
    fun `hex and bytesToStr legado-E helpers work inside SafeScriptEngine`() {
        assertEquals("68656c6c6f", eval("java.hexEncodeToString('hello')"))
        assertEquals("hello", eval("java.hexDecodeToString('68656c6c6f')"))
        assertEquals("hello 世界", eval("java.hexDecodeToString(java.hexEncodeToString('hello 世界'))"))
        assertEquals(
            "hello",
            eval("var b = java.hexDecodeToByteArray('68656c6c6f'); java.bytesToStr(b)")
        )
        assertEquals(
            "中文",
            eval("java.bytesToStr(java.hexDecodeToByteArray('d6d0cec4'), 'GBK')")
        )
        assertEquals(
            "hello 世界",
            eval("java.bytesToStr(java.strToBytes('hello 世界'))")
        )
        assertEquals(
            "中文",
            eval("java.bytesToStr(java.strToBytes('中文', 'GBK'), 'GBK')")
        )
    }
}
