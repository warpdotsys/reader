package io.legado.app.data.entities

/**
 * 阅读书签：记录某章某处的字符偏移与选中原文，用于在正文里定位回跳。
 */
data class Bookmark(
    val time: Long = System.currentTimeMillis(),
    /*
     * 书签属于哪本书。
     *
     * 原来没有这个字段：前端发上来的 bookUrl 在 JSON→实体 的转换里被直接丢掉，
     * 存下来的书签只有 bookName + bookAuthor。
     * 后果是同名同作者的两本书共用一个书签池，前端也没法按 URL 过滤。
     *
     * 默认空串 —— 已有的老书签反序列化时不受影响（它们本来就是空）。
     */
    val bookUrl: String = "",
    val bookName: String = "",
    val bookAuthor: String = "",
    var chapterIndex: Int = 0,
    var chapterPos: Int = 0,
    var chapterName: String = "",
    var bookText: String = "",
    var content: String = ""
)
