package io.legado.app.model.analyzeRule

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AnalyzeRuleJsListTest {

    @Test
    fun `native java list from script is normalized for string and element rules`() {
        val script = "var l = new Packages.java.util.ArrayList(); l.add('a'); l.add('b'); l"
        val rule = AnalyzeRule(Book(), BookSource()).setContent("<div></div>")

        assertEquals(listOf("a", "b"), rule.getStringList("@js:$script"))

        rule.setContent("<div></div>")
        assertEquals(listOf("a", "b"), rule.getElements("@js:$script").map { it.toString() })
    }

    @Test
    fun `baseUrl template works when current content is jsoup elements`() {
        val rule = AnalyzeRule(Book(), BookSource())
            .setContent(Jsoup.parse("<div class='menu'><p>x</p></div>").select("div.menu"))
            .setBaseUrl("https://m.biquge365.net/shu/344442/")
        rule.setRedirectUrl("https://m.biquge365.net/shu/344442/")

        assertEquals(
            "https://m.biquge365.net/shu/344442_1/",
            rule.getString("{{baseUrl}}##/$##_1/", null, true)
        )
    }

    @Test
    fun `indexed jsoup toc selector selects the third ul`() {
        val html = "<html><body><ul><li>meta</li></ul><ul><li>recent</li></ul><ul><li>c1</li><li>c2</li></ul></body></html>"
        val rule = AnalyzeRule(Book(), BookSource()).setContent(html)
        assertEquals(2, rule.getElements("ul.2@li").size)
    }

    @Test
    fun `query parameter beginning with times is not decoded as html entity`() {
        val json = """{"turl":"https://ocean.shuqireader.com/chapterlist?bookId=9379639&timestamp=1797784990"}"""
        val rule = AnalyzeRule(Book(), BookSource()).setContent(json)

        assertEquals(
            "https://ocean.shuqireader.com/chapterlist?bookId=9379639&timestamp=1797784990",
            rule.getString("$.turl", null, true)
        )
    }

    @Test
    fun `complete html entities are still decoded`() {
        val rule = AnalyzeRule(Book(), BookSource()).setContent("""{"text":"A&nbsp;B &amp; C"}""")

        assertEquals("A\u00a0B & C", rule.getString("$.text"))
    }
}
