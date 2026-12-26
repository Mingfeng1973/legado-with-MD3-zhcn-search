package io.legado.app.feature.opds.model

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/** OPDS feed 中的一个条目：要么是子目录（navigation），要么是可下载的书（acquisition）。 */
data class OpdsEntry(
    val title: String,
    val id: String,
    val href: String,
    val isDirectory: Boolean,
    val author: String = "",
    val coverUrl: String = "",
    val thumbnailUrl: String = "",
    val mimeType: String = "",
)

/** 解析后的 OPDS feed。 */
data class OpdsFeed(
    val title: String,
    val entries: List<OpdsEntry>,
    /** 服务器提供的搜索模板，含 {searchTerms} 占位符。 */
    val searchTemplate: String?,
    /** 下一页 feed 地址（rel="next"），为空表示没有更多。 */
    val nextPageUrl: String? = null,
)

/**
 * OPDS / Atom feed 解析器。基于项目已有的 XmlPullParser 用法（见 RssParserDefault）。
 * isNamespaceAware=false，默认命名空间的标签名就是 entry/link/title 等。
 */
object OpdsParser {

    private const val REL_ACQUISITION = "http://opds-spec.org/acquisition"
    private const val REL_IMAGE = "http://opds-spec.org/image"
    private const val REL_THUMBNAIL = "http://opds-spec.org/image/thumbnail"
    private const val REL_SEARCH = "search"

    /**
     * CBETA 部分搜索结果会在标题/作者中夹带缺字标记，例如 `<g ref=#CB00215/>`。
     * 这些标记的属性没有引号，而且嵌在文本节点里，KXmlParser 会直接报
     * "attr value delimiter missing"。OPDS 列表不渲染这些缺字字形，解析前去掉标签、
     * 保留其余文字即可。
     */
    private val GLYPH_TAG = Regex("</?g\\b[^>]*>")

    fun parse(xml: String, baseUrl: String? = null): OpdsFeed {
        fun resolve(href: String): String {
            if (href.isBlank()) return href
            val base = baseUrl?.takeIf { it.isNotBlank() } ?: return href
            return runCatching { java.net.URI(base).resolve(href).toString() }.getOrElse {
                runCatching { java.net.URL(java.net.URL(base), href).toString() }.getOrDefault(href)
            }
        }

        val normalizedXml = xml.replace(GLYPH_TAG, "")
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newPullParser()
        parser.setInput(StringReader(normalizedXml))

        var feedTitle = ""
        var searchTemplate: String? = null
        var nextPageUrl: String? = null
        val entries = mutableListOf<OpdsEntry>()

        var currentTitle = ""
        var currentId = ""
        var currentAuthor = ""
        var currentCover = ""
        var currentThumb = ""
        var currentMime = ""
        var currentAcquisitionHref = ""
        var currentAcquisitionPriority = 0
        var currentSubsectionHref = ""
        var inEntry = false
        var inAuthor = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "title" -> {
                        val text = parser.nextText().trim()
                        if (inEntry) currentTitle = text else if (feedTitle.isEmpty()) feedTitle = text
                    }
                    "id" -> if (inEntry) currentId = parser.nextText().trim()
                    "name" -> if (inEntry && inAuthor) currentAuthor = parser.nextText().trim()
                    "author" -> if (inEntry) inAuthor = true
                    "link" -> {
                        val rel = parser.getAttributeValue(null, "rel") ?: ""
                        val href = parser.getAttributeValue(null, "href") ?: ""
                        val type = parser.getAttributeValue(null, "type") ?: ""
                        when {
                            rel == REL_SEARCH && searchTemplate == null &&
                                href.contains("{searchTerms}") -> searchTemplate = resolve(href)
                            rel == "next" && !inEntry -> nextPageUrl = resolve(href)
                            !inEntry -> Unit
                            rel.startsWith(REL_ACQUISITION) || type.contains("epub", true) ||
                                type.contains("pdf", true) || type.contains("mobi", true) ||
                                type.contains("azw", true) || type.contains("fb2", true) -> {
                                // 同一本书有 epub/pdf/kindle 多个下载链接时优先 epub，再 pdf
                                val priority = when {
                                    type.contains("epub", true) || href.contains(".epub", true) -> 3
                                    type.contains("pdf", true) || href.contains(".pdf", true) -> 2
                                    else -> 1
                                }
                                if (priority > currentAcquisitionPriority) {
                                    currentAcquisitionHref = resolve(href)
                                    currentMime = type
                                    currentAcquisitionPriority = priority
                                }
                            }
                            rel == REL_THUMBNAIL -> currentThumb = resolve(href)
                            rel == REL_IMAGE -> currentCover = resolve(href)
                            rel.contains("subsection") || type.contains("opds-catalog") -> {
                                currentSubsectionHref = resolve(href)
                            }
                        }
                    }
                    "entry" -> {
                        inEntry = true
                        currentTitle = ""
                        currentId = ""
                        currentAuthor = ""
                        currentCover = ""
                        currentThumb = ""
                        currentMime = ""
                        currentAcquisitionHref = ""
                        currentAcquisitionPriority = 0
                        currentSubsectionHref = ""
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "author" -> inAuthor = false
                    "entry" -> {
                        val href = currentAcquisitionHref.ifBlank { currentSubsectionHref }
                        if (href.isNotBlank() && currentTitle.isNotBlank()) {
                            entries += OpdsEntry(
                                title = currentTitle,
                                id = currentId.ifBlank { href },
                                href = href,
                                isDirectory = currentAcquisitionHref.isBlank(),
                                author = currentAuthor,
                                coverUrl = currentCover,
                                thumbnailUrl = currentThumb,
                                mimeType = currentMime,
                            )
                        }
                        inEntry = false
                    }
                }
            }
            event = parser.next()
        }

        return OpdsFeed(
            title = feedTitle,
            entries = entries,
            searchTemplate = searchTemplate,
            nextPageUrl = nextPageUrl,
        )
    }

    /** 把搜索模板里的 {searchTerms} 替换为给定词（调用方负责简繁转换与编码）。 */
    fun buildSearchUrl(template: String, term: String): String =
        template.replace("{searchTerms}", term)
}
