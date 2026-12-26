package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import java.util.LinkedHashMap

/**
 * 本地解析器的小型 LRU 缓存。
 *
 * 每个解析器实例都持有拆包后的元数据/资源视图，不能只缓存“当前一本书”；
 * 同时不能让整个书架长期占住内存。键包含用户空间、书源标识、规范化路径
 * 与文件修改时间/大小，文件被替换后不会误用旧解析结果。
 */
internal class LocalBookInstanceCache<T>(
    private val maxEntries: Int = 4
) {
    private val entries = object : LinkedHashMap<String, T>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(book: Book, factory: (Book) -> T): T {
        val key = localBookCacheKey(book)
        entries[key]?.let { return it }
        return factory(book).also { entries[key] = it }
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() {
        entries.clear()
    }
}

private fun localBookCacheKey(book: Book): String {
    val file = runCatching { book.getLocalFile() }.getOrNull()
    val filePath = file?.let {
        runCatching { it.canonicalPath }.getOrElse { _ -> it.absolutePath }
    }.orEmpty()
    return buildString {
        append(book.getUserNameSpace())
        append('\u0000')
        append(book.bookUrl)
        append('\u0000')
        append(book.originName)
        append('\u0000')
        append(filePath)
        append('\u0000')
        append(file?.lastModified() ?: 0L)
        append('\u0000')
        append(file?.length() ?: 0L)
    }
}
