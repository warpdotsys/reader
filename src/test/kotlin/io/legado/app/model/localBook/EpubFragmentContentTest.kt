package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubFragmentContentTest {

    @field:TempDir
    lateinit var tempDir: Path

    @Test
    fun `epub toc keeps fragment chapters and propagates boundary metadata`() {
        EpubFile.clearCacheForTests()
        val book = createFixtureBook("fragments.epub")

        book.tocUrl = "toc"
        val tocChapters = LocalBook.getChapterList(book)
        assertEquals(
            listOf("第一章 起", "第二章 承", "第三卷 转", "第四章 合"),
            tocChapters.map { it.title }
        )
        assertEquals(
            listOf(
                "shared.xhtml#sec-a",
                "shared.xhtml#sec-b",
                "next.xhtml#sec-c",
                "appendix.xhtml#sec-d"
            ),
            tocChapters.map { it.url }
        )
        assertEquals(listOf(0, 1, 2, 3), tocChapters.map { it.index })
        assertEquals(
            listOf("sec-a", "sec-b", "sec-c", "sec-d"),
            tocChapters.map { it.startFragmentId }
        )
        assertEquals(
            listOf("sec-b", "sec-c", "sec-d", null),
            tocChapters.map { it.endFragmentId }
        )
        assertEquals(
            listOf(
                "shared.xhtml#sec-b",
                "next.xhtml#sec-c",
                "appendix.xhtml#sec-d",
                ""
            ),
            tocChapters.map { it.getVariable("nextUrl") }
        )
        assertEquals(listOf(false, false, true, false), tocChapters.map { it.isVolume })

        book.tocUrl = "spin"
        val spineChapters = LocalBook.getChapterList(book)
        assertEquals(
            listOf("Shared Resource", "Interlude", "Next", "Appendix"),
            spineChapters.map { it.title }
        )
        assertEquals(
            listOf("shared.xhtml", "interlude.xhtml", "next.xhtml", "appendix.xhtml"),
            spineChapters.map { it.url }
        )
        assertTrue(spineChapters.all { it.startFragmentId == null })
        assertTrue(spineChapters.all { it.endFragmentId == null })
        assertEquals(
            listOf("interlude.xhtml", "next.xhtml", "appendix.xhtml", ""),
            spineChapters.map { it.getVariable("nextUrl") }
        )

        book.tocUrl = "toc+spin"
        val mixedToc = LocalBook.getChapterList(book)
        assertEquals(tocChapters.map { it.url }, mixedToc.map { it.url })
        assertEquals(tocChapters.map { it.startFragmentId }, mixedToc.map { it.startFragmentId })
        assertEquals(tocChapters.map { it.endFragmentId }, mixedToc.map { it.endFragmentId })
        assertEquals(tocChapters.map { it.getVariable("nextUrl") }, mixedToc.map { it.getVariable("nextUrl") })

        book.tocUrl = "toc<spin"
        val mixedTocSpinTitle = LocalBook.getChapterList(book)
        assertEquals(
            listOf("第一章 起", "第二章 承", "Next", "Appendix"),
            mixedTocSpinTitle.map { it.title }
        )
        assertEquals(tocChapters.map { it.url }, mixedTocSpinTitle.map { it.url })

        book.tocUrl = "spin+toc"
        val mixedSpine = LocalBook.getChapterList(book)
        assertEquals(spineChapters.map { it.url }, mixedSpine.map { it.url })
        assertEquals(spineChapters.map { it.getVariable("nextUrl") }, mixedSpine.map { it.getVariable("nextUrl") })

        book.tocUrl = "spin<toc"
        val mixedSpineTocTitle = LocalBook.getChapterList(book)
        assertEquals(
            listOf("Shared Resource", "Interlude", "第三卷 转", "第四章 合"),
            mixedSpineTocTitle.map { it.title }
        )
        assertEquals(spineChapters.map { it.url }, mixedSpineTocTitle.map { it.url })
    }

    @Test
    fun `epub content trims fragments spans resources and cleans markup`() {
        EpubFile.clearCacheForTests()
        val book = createFixtureBook("content.epub")
        book.tocUrl = "toc"
        val chapters = LocalBook.getChapterList(book)

        val rawFirst = LocalBook.getContent(book, chapters[0]).orEmpty()
        val rawFirstText = Jsoup.parseBodyFragment(rawFirst).text()
        assertTrue(rawFirstText.contains("HEADING-ALPHA"), rawFirstText)
        assertTrue(rawFirstText.contains("hàn"), rawFirstText)
        assertTrue(rawFirstText.contains("lóng"), rawFirstText)
        assertTrue(rawFirstText.contains("ALPHA-BODY"), rawFirstText)
        assertFalse(rawFirstText.contains("PRELUDE-BEFORE"), rawFirstText)
        assertFalse(rawFirstText.contains("BETA-BODY"), rawFirstText)
        assertFalse(rawFirstText.contains("SCRIPT-LEAK"), rawFirstText)
        assertFalse(rawFirstText.contains("STYLE-LEAK"), rawFirstText)
        assertFalse(rawFirstText.contains("HIDDEN-NOTE"), rawFirstText)
        assertFalse(rawFirstText.contains("HIDDEN-SPACED"), rawFirstText)
        assertFalse(rawFirstText.contains("INNER-TITLE-LEAK"), rawFirstText)
        assertImageSources(rawFirst, listOf("pic%20one.png", "pic one.png"))

        book.setDelTag(Book.hTag)
        book.setDelTag(Book.rubyTag)

        val first = LocalBook.getContent(book, chapters[0]).orEmpty()
        val firstText = Jsoup.parseBodyFragment(first).text()
        assertTrue(firstText.contains("注汉字与龙魂。"), firstText)
        assertTrue(firstText.contains("ALPHA-BODY"), firstText)
        assertFalse(firstText.contains("HEADING-ALPHA"), firstText)
        assertFalse(firstText.contains("hàn"), firstText)
        assertFalse(firstText.contains("lóng"), firstText)
        assertFalse(firstText.contains("PRELUDE-BEFORE"), firstText)
        assertFalse(firstText.contains("BETA-BODY"), firstText)
        assertFalse(firstText.contains("SCRIPT-LEAK"), firstText)
        assertFalse(firstText.contains("HIDDEN-NOTE"), firstText)
        assertImageSources(first, listOf("pic%20one.png", "pic one.png"))

        val second = LocalBook.getContent(book, chapters[1]).orEmpty()
        val secondText = Jsoup.parseBodyFragment(second).text()
        assertTrue(secondText.contains("BETA-BODY"), secondText)
        assertTrue(secondText.contains("SHARED-TAIL"), secondText)
        assertTrue(secondText.contains("INTERLUDE-BODY"), secondText)
        assertTrue(secondText.contains("NEXT-PREFIX-BEFORE-C"), secondText)
        assertTrue(secondText.contains("NEXT-NESTED-PREFIX"), secondText)
        assertFalse(secondText.contains("HEADING-BETA"), secondText)
        assertFalse(secondText.contains("HEADING-GAMMA"), secondText)
        assertFalse(secondText.contains("GAMMA-BODY"), secondText)
        assertFalse(secondText.contains("ALPHA-BODY"), secondText)
        val secondImages = Jsoup.parseBodyFragment(second).select("img").map { it.attr("src") }
        assertEquals(2, secondImages.size, second)
        assertTrue(secondImages.all { it.endsWith("cn.png") || it.endsWith("%E4%B8%AD%E6%96%87%E5%9B%BE.png") }, secondImages.toString())

        val third = LocalBook.getContent(book, chapters[2]).orEmpty()
        val thirdText = Jsoup.parseBodyFragment(third).text()
        assertTrue(thirdText.contains("GAMMA-BODY"), thirdText)
        assertTrue(thirdText.contains("GAMMA-TAIL"), thirdText)
        assertTrue(thirdText.contains("APPENDIX-PREFIX"), thirdText)
        assertFalse(thirdText.contains("HEADING-GAMMA"), thirdText)
        assertFalse(thirdText.contains("AFTER-HEADING"), thirdText)
        assertFalse(thirdText.contains("APPENDIX-BODY"), thirdText)
        assertFalse(thirdText.contains("APPENDIX-END"), thirdText)

        val fourth = LocalBook.getContent(book, chapters[3]).orEmpty()
        val fourthText = Jsoup.parseBodyFragment(fourth).text()
        assertTrue(fourthText.contains("AFTER-HEADING"), fourthText)
        assertTrue(fourthText.contains("APPENDIX-BODY"), fourthText)
        assertTrue(fourthText.contains("APPENDIX-END"), fourthText)
        assertFalse(fourthText.contains("HEADING-DELTA"), fourthText)
        assertFalse(fourthText.contains("APPENDIX-PREFIX"), fourthText)

        val legacyChapter = io.legado.app.data.entities.BookChapter(
            url = "next.xhtml",
            title = "旧缓存章节",
            index = 2,
            bookUrl = book.bookUrl
        )
        assertNull(legacyChapter.getVariable("nextUrl"))
        val legacyText = Jsoup.parseBodyFragment(
            LocalBook.getContent(book, legacyChapter).orEmpty()
        ).text()
        assertTrue(legacyText.contains("NEXT-PREFIX-BEFORE-C"), legacyText)
        assertTrue(legacyText.contains("GAMMA-BODY"), legacyText)
        assertTrue(legacyText.contains("GAMMA-TAIL"), legacyText)
        assertFalse(legacyText.contains("APPENDIX-PREFIX"), legacyText)
        assertFalse(legacyText.contains("ALPHA-BODY"), legacyText)
    }

    @Test
    fun `epub toc mode falls back to spine when navigation is absent`() {
        EpubFile.clearCacheForTests()
        val file = tempDir.resolve("localStore/no-toc.epub").toFile().also {
            it.parentFile.mkdirs()
        }
        writeZip(
            file,
            linkedMapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to """
                    <?xml version="1.0"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                """.trimIndent(),
                "OEBPS/content.opf" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>无目录 EPUB</dc:title>
                      </metadata>
                      <manifest>
                        <item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="c2" href="chapter2.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="c1"/>
                        <itemref idref="c2"/>
                      </spine>
                    </package>
                """.trimIndent(),
                "OEBPS/chapter1.xhtml" to
                    "<html><head><title>Spine First</title></head><body><p>一</p></body></html>",
                "OEBPS/chapter2.xhtml" to
                    "<html><head><title>Spine Second</title></head><body><p>二</p></body></html>"
            )
        )
        val book = Book(
            bookUrl = "local-${UUID.randomUUID()}",
            origin = "loc_book",
            originName = file.absolutePath,
            name = "无目录 EPUB",
            author = "",
            tocUrl = "toc"
        ).apply {
            setUserNameSpace("epub-no-toc-${UUID.randomUUID()}")
            setRootDir(tempDir.toString())
        }

        val chapters = LocalBook.getChapterList(book)
        assertEquals(listOf("Spine First", "Spine Second"), chapters.map { it.title })
        assertEquals(listOf("chapter1.xhtml", "chapter2.xhtml"), chapters.map { it.url })
        assertEquals(listOf("chapter2.xhtml", ""), chapters.map { it.getVariable("nextUrl") })
    }

    private fun assertImageSources(html: String, expectedSuffixes: List<String>) {
        val sources = Jsoup.parseBodyFragment(html).select("img").map { it.attr("src") }
        assertTrue(
            sources.any { src -> expectedSuffixes.any { src.endsWith(it) } },
            "expected image suffix $expectedSuffixes in $sources"
        )
    }

    private fun createFixtureBook(fileName: String): Book {
        val file = tempDir.resolve("localStore/$fileName").toFile().also {
            it.parentFile.mkdirs()
        }
        writeZip(file, fragmentEpubEntries())
        return Book(
            bookUrl = "local-${UUID.randomUUID()}",
            origin = "loc_book",
            originName = file.absolutePath,
            name = "Fragment Fixture",
            author = "",
            tocUrl = "toc"
        ).apply {
            setUserNameSpace("epub-fragment-${UUID.randomUUID()}")
            setRootDir(tempDir.toString())
        }
    }

    private fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    private fun fragmentEpubEntries(): Map<String, String> = linkedMapOf(
        "mimetype" to "application/epub+zip",
        "META-INF/container.xml" to """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent(),
        "OEBPS/content.opf" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Fragment Fixture</dc:title>
                <dc:creator>Fragment Author</dc:creator>
              </metadata>
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="shared" href="shared.xhtml" media-type="application/xhtml+xml"/>
                <item id="interlude" href="interlude.xhtml" media-type="application/xhtml+xml"/>
                <item id="next" href="next.xhtml" media-type="application/xhtml+xml"/>
                <item id="appendix" href="appendix.xhtml" media-type="application/xhtml+xml"/>
                <item id="pic" href="Images/pic%20one.png" media-type="image/png"/>
                <item id="cn" href="Images/cn.png" media-type="image/png"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="shared"/>
                <itemref idref="interlude"/>
                <itemref idref="next"/>
                <itemref idref="appendix"/>
              </spine>
            </package>
        """.trimIndent(),
        "OEBPS/toc.ncx" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>
                <navPoint id="n1" playOrder="1">
                  <navLabel><text>第一章 起</text></navLabel>
                  <content src="shared.xhtml#sec-a"/>
                </navPoint>
                <navPoint id="n2" playOrder="2">
                  <navLabel><text>第二章 承</text></navLabel>
                  <content src="shared.xhtml#sec-b"/>
                </navPoint>
                <navPoint id="n3" playOrder="3">
                  <navLabel><text>第三卷 转</text></navLabel>
                  <content src="next.xhtml#sec-c"/>
                  <navPoint id="n4" playOrder="4">
                    <navLabel><text>第四章 合</text></navLabel>
                    <content src="appendix.xhtml#sec-d"/>
                  </navPoint>
                </navPoint>
              </navMap>
            </ncx>
        """.trimIndent(),
        "OEBPS/shared.xhtml" to """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:xlink="http://www.w3.org/1999/xlink">
            <head><title>Shared Resource</title><style>.book-style{color:red}</style></head>
            <body>
              <p>PRELUDE-BEFORE</p>
              <h2 id="sec-a">HEADING-ALPHA</h2>
              <p>注<ruby>汉<rp>(</rp><rt>hàn</rt><rp>)</rp></ruby>字与<ruby>龙<rp>（</rp><rt>lóng</rt><rp>）</rp></ruby>魂。</p>
              <div style="display: none;"><p>HIDDEN-NOTE</p></div>
              <p style="color:red; DISPLAY : NONE">HIDDEN-SPACED</p>
              <svg xmlns="http://www.w3.org/2000/svg"><title>INNER-TITLE-LEAK</title></svg>
              <script>window.__leak='SCRIPT-LEAK';</script>
              <style>.leak{content:'STYLE-LEAK'}</style>
              <p>ALPHA-BODY</p>
              <svg xmlns="http://www.w3.org/2000/svg"><image xlink:href="Images/pic%20one.png" /></svg>
              <h2 id="sec-b">HEADING-BETA</h2>
              <p>BETA-BODY</p>
              <div class="tail"><p>SHARED-TAIL</p></div>
              <svg xmlns="http://www.w3.org/2000/svg"><image xlink:href="Images/cn.png" /></svg>
            </body>
            </html>
        """.trimIndent(),
        "OEBPS/interlude.xhtml" to """
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Interlude</title></head><body>
              <p>INTERLUDE-BODY</p>
              <img src="Images/cn.png" alt="cn"/>
            </body></html>
        """.trimIndent(),
        "OEBPS/next.xhtml" to """
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Next</title></head><body>
              <p>NEXT-PREFIX-BEFORE-C</p>
              <div class="nested-prefix"><p>NEXT-NESTED-PREFIX</p></div>
              <h2 id="sec-c">HEADING-GAMMA</h2>
              <p>GAMMA-BODY</p>
              <p>GAMMA-TAIL</p>
            </body></html>
        """.trimIndent(),
        "OEBPS/appendix.xhtml" to """
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Appendix</title></head><body>
              <p>APPENDIX-PREFIX</p>
              <div class="appendix-heading"><h2 id="sec-d">HEADING-DELTA</h2><p>AFTER-HEADING</p></div>
              <p>APPENDIX-BODY</p>
              <p>APPENDIX-END</p>
            </body></html>
        """.trimIndent(),
        "OEBPS/Images/pic one.png" to "png-one",
        "OEBPS/Images/cn.png" to "png-two"
    )
}
