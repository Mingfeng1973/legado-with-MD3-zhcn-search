package io.legado.app.feature.opds.model

import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** OPDS 服务器固定配置。CBETA 是繁体站，需要完整浏览器 UA 与 Atom Accept 头。 */
object OpdsRepository {

    const val DEFAULT_CATALOG_URL = "https://www.cbeta.org/opds"
    const val CATALOG_NAME = "CBETA OPDS"

    val builtInServer get() = OpdsServer(CATALOG_NAME, DEFAULT_CATALOG_URL)

    private const val USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/123.0.0.0 Safari/537.36"
    private const val ACCEPT = "application/atom+xml,application/xml;q=0.9,text/xml;q=0.8,*/*;q=0.7"

    /** 简体关键词转繁体（CBETA 用繁体检索），复用项目完整的简繁词典。 */
    fun toTraditional(text: String): String = ChineseUtils.s2t(text)

    /** 解析自定义服务器列表 JSON。 */
    fun parseServers(json: String?): List<OpdsServer> =
        GSON.fromJsonArray<OpdsServer>(json).getOrDefault(emptyList())
            .filter { it.url.isNotBlank() }

    /** 序列化自定义服务器列表。 */
    fun serializeServers(servers: List<OpdsServer>): String = GSON.toJson(servers)

    /** 拉取并解析 OPDS feed。 */
    suspend fun loadFeed(url: String): OpdsFeed = withContext(Dispatchers.IO) {
        val body = okHttpClient.newCallResponseBody {
            url(url)
            header("User-Agent", USER_AGENT)
            header("Accept", ACCEPT)
            header("Accept-Language", "zh-TW,zh;q=0.9")
        }.string()
        OpdsParser.parse(body, url)
    }

    /** 用搜索模板构造搜索 URL（关键词先转繁体再 URL 编码）。 */
    fun buildSearchUrl(template: String, keyword: String): String {
        val traditional = toTraditional(keyword)
        val encoded = java.net.URLEncoder.encode(traditional, "UTF-8")
        return OpdsParser.buildSearchUrl(template, encoded)
    }

    /** 把 OPDS 里的 epub 直链下载并导入书架。返回导入的书名。 */
    suspend fun downloadToShelf(entry: OpdsEntry): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = sanitizeFileName(entry.title) + ".epub"
            val book = LocalBook.importFileOnLine(entry.href, fileName)
            book.name.ifBlank { entry.title }
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80).trim()
}
