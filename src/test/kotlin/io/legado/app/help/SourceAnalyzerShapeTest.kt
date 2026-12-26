package io.legado.app.help

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SourceAnalyzerShapeTest {

    @Test
    fun `modern source without toc rule keeps search and rate fields`() {
        val source = SourceAnalyzer.jsonToBookSource(
            """
            {
              "bookSourceUrl": "https://example.test/source/modern",
              "bookSourceName": "Search Only",
              "concurrentRate": "1/1200",
              "searchUrl": "https://example.test/search?key={{key}}",
              "ruleSearch": {
                "bookList": "li.item",
                "name": "h2@text",
                "author": "span.author@text",
                "bookUrl": "a@href"
              }
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals("1/1200", source.concurrentRate)
        assertEquals("https://example.test/search?key={{key}}", source.searchUrl)
        assertEquals("li.item", source.searchRule.bookList)
        assertEquals("h2@text", source.searchRule.name)
        assertEquals("span.author@text", source.searchRule.author)
        assertEquals("a@href", source.searchRule.bookUrl)
    }

    @Test
    fun `legacy source still maps old search fields`() {
        val source = SourceAnalyzer.jsonToBookSource(
            """
            {
              "bookSourceUrl": "https://example.test/source/legacy",
              "bookSourceName": "Legacy",
              "ruleSearchUrl": "/search?key=searchKey",
              "ruleSearchList": "li.item",
              "ruleSearchName": "h2@text",
              "ruleSearchNoteUrl": "a@href"
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals("li.item", source.searchRule.bookList)
        assertEquals("h2@text", source.searchRule.name)
        assertEquals("a@href", source.searchRule.bookUrl)
    }

    @Test
    fun `legacy source keeps optional custom button and login metadata`() {
        val source = SourceAnalyzer.jsonToBookSource(
            """
            {
              "bookSourceUrl": "https://example.test/source/legacy-extra",
              "bookSourceName": "Legacy Extra",
              "ruleSearchUrl": "/search?key=searchKey",
              "customButton": true,
              "variableComment": "旧版变量说明",
              "exploreScreen": "旧版筛选说明"
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals(true, source.customButton)
        assertEquals("旧版变量说明", source.variableComment)
        assertEquals("旧版筛选说明", source.exploreScreen)
    }
}
