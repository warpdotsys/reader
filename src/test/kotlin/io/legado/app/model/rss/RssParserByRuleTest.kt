package io.legado.app.model.rss

import io.legado.app.data.entities.RssSource
import io.legado.app.model.analyzeRule.RuleData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RssParserByRuleTest {
    private fun source(ruleImage: String?) = RssSource(
        sourceUrl = "https://rss.example/feed-a",
        sourceName = "RSS fixture",
        ruleArticles = "article.rss-item",
        ruleTitle = "h2@text",
        ruleLink = "h2 a@href",
        rulePubDate = "time@text",
        ruleDescription = "p.desc@text",
        ruleImage = ruleImage
    )

    private val body = """
        <!doctype html><html><body>
          <article class="rss-item">
            <h2><a href="/article/1">Article One</a></h2>
            <time>2026-12-23</time>
            <p class="desc">summary</p>
            <img class="thumb" src="/cover.jpg" />
          </article>
        </body></html>
    """.trimIndent()

    @Test
    fun `missing image rule stays null instead of resolving feed URL`() {
        val (articles, nextUrl) = RssParserByRule.parseXML(
            "A",
            "https://rss.example/feed-a/<one,two>",
            body,
            source(ruleImage = null),
            RuleData(),
            null
        )

        assertEquals(1, articles.size)
        assertNull(articles.first().image)
        assertEquals("https://rss.example/article/1", articles.first().link)
        assertEquals("", nextUrl)
    }

    @Test
    fun `configured image rule still resolves absolute image URL`() {
        val (articles, _) = RssParserByRule.parseXML(
            "A",
            "https://rss.example/feed-a/one",
            body,
            source(ruleImage = "img.thumb@src"),
            RuleData(),
            null
        )

        assertEquals("https://rss.example/cover.jpg", articles.first().image)
    }
}