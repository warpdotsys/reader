package io.legado.app.model.analyzeRule

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.SafeScriptEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mozilla.javascript.NativeObject

class AnalyzeRuleMatrixTest {

    private fun rule(content: Any): AnalyzeRule {
        return AnalyzeRule(Book(), BookSource()).setContent(content)
    }

    @Test
    fun `explicit css prefix and double-at escape select html elements`() {
        val html = """
            <div id="box">
              <ul>
                <li class="row" data-id="alpha">Alpha</li>
                <li class="row" data-id="beta">Beta</li>
              </ul>
            </div>
        """.trimIndent()
        val rule = rule(html)

        assertEquals(listOf("alpha", "beta"), rule.getStringList("@CSS:li.row@data-id"))
        assertEquals(listOf("alpha", "beta"), rule.getStringList("@@@CSS:li.row@data-id"))
        assertEquals("Alpha\nBeta", rule.getString("@@div#box li.row@text"))
    }

    @Test
    fun `jsoup indices support negative list range step and exclusion`() {
        val html = "<ul>" + (0..5).joinToString("") { "<li>$it</li>" } + "</ul>"
        val rule = rule(html)

        assertEquals(listOf("5"), rule.getStringList("li[-1]@text"))
        assertEquals(listOf("1", "2", "3", "4"), rule.getStringList("li[1:4]@text"))
        assertEquals(listOf("0", "2", "4"), rule.getStringList("li[0:5:2]@text"))
        assertEquals(listOf("0", "5"), rule.getStringList("li[!1:4]@text"))
    }

    @Test
    fun `xpath resolves attributes and text through automatic and explicit modes`() {
        val html = """
            <ul>
              <li class="pick" data-v="one">Alpha</li>
              <li class="pick" data-v="two">Beta</li>
            </ul>
        """.trimIndent()
        val rule = rule(html)

        assertEquals(listOf("one", "two"), rule.getStringList("//li[@class='pick']/@data-v"))
        assertEquals("Alpha\nBeta", rule.getString("@XPath://li[@class='pick']/text()"))
    }

    @Test
    fun `jsonpath supports embedded templates and all combination operators`() {
        val json = """
            {
              "idx": 1,
              "items": [{"name":"low"},{"name":"mid"},{"name":"high"}],
              "left": ["L1","L2"],
              "right": ["R1","R2"]
            }
        """.trimIndent()
        val rule = rule(json)

        assertEquals("mid", rule.getString("$.items[{$.idx}].name"))
        assertEquals(listOf("L1", "L2", "R1", "R2"), rule.getStringList("$.left[*] && $.right[*]"))
        assertEquals(listOf("L1", "R1", "L2", "R2"), rule.getStringList("$.left[*] %% $.right[*]"))
        assertEquals(listOf("L1", "L2"), rule.getStringList("$.missing[*] || $.left[*]"))
    }

    @Test
    fun `regex chain maps captures and backreferences replace matched groups`() {
        val chain = rule("num-1234")
        assertEquals(
            listOf(listOf("12", "1", "2"), listOf("34", "3", "4")),
            chain.getElements(":num-(\\d+)&&(\\d)(\\d)")
        )

        val replacement = rule("<span data-v='alpha-beta'>x</span>")
        assertEquals(
            "beta-alpha",
            replacement.getString("span@data-v##(\\w+)-(\\w+)##\$2-\$1")
        )
    }

    @Test
    fun `native object list field applies replacement to every item`() {
        val native = SafeScriptEngine.eval("({items:['aa','bb'], title:'T'})", emptyMap())
        val rule = AnalyzeRule(Book(), BookSource())

        assert(native is NativeObject)
        assertEquals(listOf("aa", "bb"), rule.getStringList("items", native))
        assertEquals(listOf("AA", "bb"), rule.getStringList("items##a##A", native))
    }

    @Test
    fun `put evaluates source rules into persistent variables`() {
        val rule = rule("<div id='meta' data-cls='target'></div>")

        rule.getString("""@put:{"cls":"#meta@data-cls"}""")

        assertEquals("target", rule.get("cls"))
    }

    @Test
    fun `get expands stored variable values`() {
        val rule = rule("<div class='target'>Hit</div>")
        rule.put("cls", "target")

        assertEquals("target", rule.getString("@get:{cls}"))
    }

    @Test
    fun `or chooses first non-empty result in jsoup xpath and jsonpath`() {
        val html = rule("""
            <ul>
              <li class="left">L1</li>
              <li class="left">L2</li>
              <li class="right">R1</li>
            </ul>
        """.trimIndent())
        assertEquals(listOf("L1", "L2"), html.getStringList("li.none@text || li.left@text"))
        assertEquals(
            listOf("L1", "L2"),
            html.getStringList("//li[@class='none']/text() || //li[@class='left']/text()")
        )

        val json = rule("""{"left":["L1","L2"],"empty":[]}""")
        assertEquals(listOf("L1", "L2"), json.getStringList("$.empty[*] || $.left[*]"))
    }

    @Test
    fun `interleave alternates results in jsoup xpath and jsonpath`() {
        val html = rule("""
            <ul>
              <li class="left">L1</li>
              <li class="left">L2</li>
              <li class="right">R1</li>
              <li class="right">R2</li>
            </ul>
        """.trimIndent())
        assertEquals(
            listOf("L1", "R1", "L2", "R2"),
            html.getStringList("li.left@text %% li.right@text")
        )
        assertEquals(
            listOf("L1", "R1", "L2", "R2"),
            html.getStringList("//li[@class='left']/text() %% //li[@class='right']/text()")
        )

        val json = rule("""{"left":["L1","L2"],"right":["R1","R2"]}""")
        assertEquals(
            listOf("L1", "R1", "L2", "R2"),
            json.getStringList("$.left[*] %% $.right[*]")
        )
    }

    @Test
    fun `four segment replacement transforms only the first matched group`() {
        val rule = rule("<p>prefix foo foo suffix</p>")

        assertEquals("prefix bar bar suffix", rule.getString("p@text##foo##bar"))
        assertEquals("bar", rule.getString("p@text##foo##bar##"))
        assertEquals("Xf", rule.getString("p@text##(f)oo##X\$1##"))
    }
}
