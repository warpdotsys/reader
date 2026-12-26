package com.htmake.reader.api.controller

import io.vertx.core.json.JsonArray
import io.vertx.core.json.JsonObject

/**
 * Builds the lookup used by the batch shelf-delete route from the request
 * entries themselves. The legacy implementation read the author from the
 * shelf at the request index, which failed for subsets and threw when a
 * request contained more entries than the shelf.
 */
internal data class BookDeleteIndex(
    val bookUrls: Set<String>,
    val nameAuthors: Set<BookNameAuthor>
) {
    val size: Int
        get() = bookUrls.size + nameAuthors.size

    val isEmpty: Boolean
        get() = bookUrls.isEmpty() && nameAuthors.isEmpty()

    fun contains(book: JsonObject): Boolean {
        val bookUrl = book.getString("bookUrl", "").orEmpty()
        if (bookUrl.isNotEmpty() && bookUrl in bookUrls) {
            return true
        }
        val name = book.getString("name", "").orEmpty()
        if (name.isEmpty()) return false
        val author = book.getString("author", "").orEmpty()
        return BookNameAuthor(name, author) in nameAuthors
    }
}

internal data class BookNameAuthor(
    val name: String,
    val author: String
)

internal fun buildBookDeleteIndex(bookJsonArray: JsonArray): BookDeleteIndex {
    val bookUrls = linkedSetOf<String>()
    val nameAuthors = linkedSetOf<BookNameAuthor>()
    for (i in 0 until bookJsonArray.size()) {
        val book = bookJsonArray.getJsonObject(i) ?: continue
        val bookUrl = book.getString("bookUrl", "").orEmpty()
        if (bookUrl.isNotEmpty()) {
            bookUrls.add(bookUrl)
        }
        val name = book.getString("name", "").orEmpty()
        val author = book.getString("author", "").orEmpty()
        if (name.isNotEmpty()) {
            nameAuthors.add(BookNameAuthor(name, author))
        }
    }
    return BookDeleteIndex(bookUrls, nameAuthors)
}

internal fun isBookInDeleteIndex(book: JsonObject, index: BookDeleteIndex): Boolean =
    index.contains(book)
