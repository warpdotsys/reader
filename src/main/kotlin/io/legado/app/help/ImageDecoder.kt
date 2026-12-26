package io.legado.app.help

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource

/**
 * 书源图片二次解密。
 *
 * 规则拿到 `result`（原始 bytes）、`src`（图片地址）与 `book`，返回解密后的 bytes。
 * 未配置规则时原样返回；规则失败或返回值不是字节数组时返回 null，调用方不能把密文写进缓存。
 */
object ImageDecoder {

    fun decodeContent(
        src: String,
        bytes: ByteArray,
        source: BookSource?,
        book: Book? = null
    ): ByteArray? {
        return decode(src, bytes, source?.contentRule?.imageDecode, source, book)
    }

    fun decodeCover(
        src: String,
        bytes: ByteArray,
        source: BookSource?,
        book: Book? = null
    ): ByteArray? {
        return decode(src, bytes, source?.coverDecodeJs, source, book)
    }

    private fun decode(
        src: String,
        bytes: ByteArray,
        ruleJs: String?,
        source: BookSource?,
        book: Book?
    ): ByteArray? {
        if (ruleJs.isNullOrBlank()) return bytes
        if (source == null) return null
        val evaluation = source.evalJSDetailed(ruleJs) {
            put("result", bytes)
            put("src", src)
            put("book", book)
        }
        if (evaluation.failure != null) return null
        return toByteArray(evaluation.value)
    }

    private fun toByteArray(value: Any?): ByteArray? {
        return when (value) {
            is ByteArray -> value
            is Array<*> -> ByteArray(value.size) { index ->
                (value[index] as? Number)?.toInt()?.toByte()
                    ?: return null
            }
            is Collection<*> -> ByteArray(value.size) { index ->
                (value.elementAt(index) as? Number)?.toInt()?.toByte()
                    ?: return null
            }
            else -> null
        }
    }
}
