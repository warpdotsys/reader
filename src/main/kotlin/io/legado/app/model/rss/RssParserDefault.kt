package io.legado.app.model.rss

import io.legado.app.data.entities.RssArticle
import io.legado.app.model.DebugLog
import mu.KotlinLogging
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader
import java.util.regex.Pattern

object RssParserDefault {

    private val logger = KotlinLogging.logger {}

    private const val RSS_ITEM = "item"

    /*
     * Atom 支持。
     *
     * 原来这里只认 RSS 2.0 的那套标签（item / pubDate / description /
     * content:encoded）。**Atom 一个都不认**：它的条目叫 entry，时间是
     * published/updated，摘要是 summary，链接是 <link href="…"/> 的属性。
     *
     * 后果：任何 Atom 源（包括阮一峰这类最常见的个人博客）解析出来 0 条，
     * 而且**没有任何提示** —— 用户只看到「空列表」，不知道是源的问题还是
     * 解析不支持。实测 ruanyifeng.com/blog/atom.xml 就是 0 条。
     */
    private const val ATOM_ITEM = "entry"
    private const val ATOM_ITEM_LINK_HREF = "href"
    private const val ATOM_ITEM_PUBLISHED = "published"
    private const val ATOM_ITEM_UPDATED = "updated"
    private const val ATOM_ITEM_SUMMARY = "summary"
    private const val ATOM_ITEM_CONTENT = "content"
    private const val RSS_ITEM_TITLE = "title"
    private const val RSS_ITEM_LINK = "link"
    private const val RSS_ITEM_CATEGORY = "category"
    private const val RSS_ITEM_THUMBNAIL = "media:thumbnail"
    private const val RSS_ITEM_ENCLOSURE = "enclosure"
    private const val RSS_ITEM_DESCRIPTION = "description"
    private const val RSS_ITEM_CONTENT = "content:encoded"
    private const val RSS_ITEM_PUB_DATE = "pubDate"
    private const val RSS_ITEM_TIME = "time"
    private const val RSS_ITEM_URL = "url"
    private const val RSS_ITEM_TYPE = "type"

    @Throws(XmlPullParserException::class, IOException::class)
    fun parseXML(
        sortName: String,
        xml: String,
        sourceUrl: String,
        debugLog: DebugLog?
    ): Pair<List<RssArticle>, String> {
        val articleList = ArrayList<RssArticle>()
        var currentArticle = RssArticle()
        /*
         * 不用 XmlPullParserFactory。
         *
         * 原来写的是：
         *   XmlPullParserFactory.newInstance("org.kxml2.io.KXmlParser ...", context)
         *   factory.newPullParser()
         *
         * 在这个 Spring Boot fat jar 里，工厂内部那句
         * `Class.forName(name, true, context.getClassLoader())` 一个都加载不到，
         * 于是 newPullParser() 抛：
         *   XmlPullParserException: No valid parser classes found in parameter
         *   classNames to newInstance() that contained 'org.kxml2.io.KXmlParser ...'
         *
         * 结果 **RSS 订阅完全不能用**，任何 feed 都解析失败。
         *
         * kxml2 是本项目内置源码（src/main/java/org/kxml2），Kotlin 编译期看不到
         * 它（只能靠反射），所以这里依次尝试几个 ClassLoader，把失败原因打到日志里，
         * 哪个能加载就用哪个。
         */
        val xmlPullParser: XmlPullParser = run {
            val loaders = listOfNotNull(
                RssParserDefault::class.java.classLoader,
                Thread.currentThread().contextClassLoader,
                XmlPullParser::class.java.classLoader
            ).distinct()
            for (cl in loaders) {
                try {
                    val cls = Class.forName("org.kxml2.io.KXmlParser", true, cl)
                    return@run cls.getDeclaredConstructor().newInstance() as XmlPullParser
                } catch (e: Throwable) {
                    logger.warn("加载 KXmlParser 失败（classLoader={}）：{}", cl, e.toString())
                }
            }
            throw IllegalStateException(
                "无法加载 XML 解析器 org.kxml2.io.KXmlParser，RSS 订阅不可用"
            )
        }
        xmlPullParser.setInput(StringReader(xml))
        var insideItem = false
        var eventType = xmlPullParser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                if (
                    xmlPullParser.name.equals(RSS_ITEM, ignoreCase = true) ||
                    xmlPullParser.name.equals(ATOM_ITEM, ignoreCase = true)
                ) {
                    insideItem = true
                } else if (xmlPullParser.name.equals(RSS_ITEM_TITLE, ignoreCase = true)) {
                    if (insideItem) {
                        currentArticle.title = xmlPullParser.nextText().trim()
                    }
                } else if (xmlPullParser.name.equals(RSS_ITEM_LINK, ignoreCase = true)) {
                    if (insideItem) {
                        // Atom 的 <link> 没有文本内容，链接在 href 属性上
                        val href = xmlPullParser.getAttributeValue(null, ATOM_ITEM_LINK_HREF)
                        if (!href.isNullOrBlank()) {
                            currentArticle.link = href.trim()
                        } else {
                            runCatching { currentArticle.link = xmlPullParser.nextText().trim() }
                        }
                    }
                } else if (xmlPullParser.name.equals(RSS_ITEM_THUMBNAIL, ignoreCase = true)) {
                    if (insideItem) {
                        currentArticle.image = xmlPullParser.getAttributeValue(null, RSS_ITEM_URL)
                    }
                } else if (xmlPullParser.name.equals(RSS_ITEM_ENCLOSURE, ignoreCase = true)) {
                    if (insideItem) {
                        val type = xmlPullParser.getAttributeValue(null, RSS_ITEM_TYPE)
                        if (type != null && type.contains("image/")) {
                            currentArticle.image =
                                xmlPullParser.getAttributeValue(null, RSS_ITEM_URL)
                        }
                    }
                } else if (
                    xmlPullParser.name.equals(RSS_ITEM_DESCRIPTION, ignoreCase = true) ||
                    xmlPullParser.name.equals(ATOM_ITEM_SUMMARY, ignoreCase = true)
                ) {
                    if (insideItem) {
                        val description = xmlPullParser.nextText()
                        currentArticle.description = description.trim()
                        if (currentArticle.image == null) {
                            currentArticle.image = getImageUrl(description)
                        }
                    }
                } else if (
                    xmlPullParser.name.equals(RSS_ITEM_CONTENT, ignoreCase = true) ||
                    xmlPullParser.name.equals(ATOM_ITEM_CONTENT, ignoreCase = true)
                ) {
                    if (insideItem) {
                        val content = xmlPullParser.nextText().trim()
                        currentArticle.content = content
                        if (currentArticle.image == null) {
                            currentArticle.image = getImageUrl(content)
                        }
                    }
                } else if (
                    xmlPullParser.name.equals(RSS_ITEM_PUB_DATE, ignoreCase = true) ||
                    xmlPullParser.name.equals(ATOM_ITEM_PUBLISHED, ignoreCase = true) ||
                    xmlPullParser.name.equals(ATOM_ITEM_UPDATED, ignoreCase = true)
                ) {
                    if (insideItem) {
                        if (xmlPullParser.next() == XmlPullParser.TEXT) {
                            currentArticle.pubDate = xmlPullParser.text.trim()
                        }
                    }
                } else if (xmlPullParser.name.equals(RSS_ITEM_TIME, ignoreCase = true) &&
                    insideItem
                ) {
                    currentArticle.pubDate = xmlPullParser.nextText()
                }
            } else if (
                eventType == XmlPullParser.END_TAG &&
                (
                    xmlPullParser.name.equals(RSS_ITEM, ignoreCase = true) ||
                        xmlPullParser.name.equals(ATOM_ITEM, ignoreCase = true)
                    )
            ) {
                insideItem = false
                currentArticle.origin = sourceUrl
                currentArticle.sort = sortName
                articleList.add(currentArticle)
                currentArticle = RssArticle()
            }
            eventType = xmlPullParser.next()
        }
        articleList.firstOrNull()?.let {
            debugLog?.log(sourceUrl, "┌获取标题")
            debugLog?.log(sourceUrl, "└${it.title}")
            debugLog?.log(sourceUrl, "┌获取时间")
            debugLog?.log(sourceUrl, "└${it.pubDate}")
            debugLog?.log(sourceUrl, "┌获取描述")
            debugLog?.log(sourceUrl, "└${it.description}")
            debugLog?.log(sourceUrl, "┌获取图片url")
            debugLog?.log(sourceUrl, "└${it.image}")
            debugLog?.log(sourceUrl, "┌获取文章链接")
            debugLog?.log(sourceUrl, "└${it.link}")
        }
        if (articleList.isEmpty()) {
            logger.warn(
                "RSS 默认解析得到 0 条：{}（既不是 RSS 2.0 的 item 也不是 Atom 的 entry，" +
                    "或者这个源需要用自定义规则）",
                sourceUrl
            )
        }
        return Pair(articleList, "")
    }

    private fun getImageUrl(input: String): String? {
        var url2: String? = null
        val patternImg = Pattern.compile("(<img [^>]*>)")
        val matcherImg = patternImg.matcher(input)
        if (matcherImg.find()) {
            val imgTag = matcherImg.group(1)
            val patternLink = Pattern.compile("src\\s*=\\s*\"([^\"]+)\"")
            val matcherLink = patternLink.matcher(imgTag)
            if (matcherLink.find()) {
                url2 = matcherLink.group(1).trim()
            }
        }
        return url2
    }
}
