package io.legado.app.feature.opds.model

import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.model.localBook.LocalBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** OPDS 服务器固定配置。CBETA 是繁体站，需要完整浏览器 UA 与 Atom Accept 头。 */
object OpdsRepository {

    const val DEFAULT_CATALOG_URL = "https://www.cbeta.org/opds"
    const val CATALOG_NAME = "CBETA OPDS"

    private const val USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/123.0.0.0 Safari/537.36"
    private const val ACCEPT = "application/atom+xml,application/xml;q=0.9,text/xml;q=0.8,*/*;q=0.7"

    /** 常用简->繁单字映射，供简体关键词搜索繁体书库。未覆盖的字原样保留。 */
    private val S2T: Map<Char, Char> = buildMap {
        listOf(
            '这' to '這', '为' to '爲', '个' to '個', '国' to '國', '时' to '時',
            '来' to '來', '们' to '們', '经' to '經', '语' to '語', '译' to '譯',
            '注' to '註', '释' to '釋', '论' to '論', '华' to '華', '严' to '嚴',
            '续' to '續', '丽' to '麗', '图' to '圖', '遗' to '遺', '兴' to '興',
            '乐' to '樂', '刚' to '剛', '净' to '淨', '觉' to '覺', '识' to '識',
            '蕴' to '蘊', '处' to '處', '无' to '無', '与' to '與', '从' to '從',
            '众' to '眾', '说' to '說', '问' to '問', '难' to '難', '广' to '廣',
            '虚' to '虛', '满' to '滿', '愿' to '願', '声' to '聲', '闻' to '聞',
            '顿' to '頓', '渐' to '漸', '摄' to '攝', '读' to '讀', '诵' to '誦',
            '写' to '寫', '养' to '養', '礼' to '禮', '忏' to '懺', '盘' to '盤',
            '罗' to '羅', '萨' to '薩', '诃' to '訶', '钞' to '鈔', '灯' to '燈',
            '录' to '錄', '汉' to '漢', '观' to '觀', '学' to '學', '习' to '習',
            '体' to '體', '会' to '會', '实' to '實', '现' to '現', '发' to '發',
            '变' to '變', '应' to '應', '缘' to '緣', '证' to '證', '报' to '報',
            '贪' to '貪', '痴' to '癡', '禅' to '禪', '师' to '師', '册' to '冊',
            '节' to '節', '页' to '頁', '种' to '種', '义' to '義', '边' to '邊',
            '书' to '書', '签' to '簽', '检' to '檢', '标' to '標', '题' to '題',
        ).forEach { (s, t) -> put(s, t) }
    }

    /** 简体关键词转繁体（CBETA 用繁体检索）。未覆盖的字原样保留。 */
    fun toTraditional(text: String): String = buildString {
        for (c in text) append(S2T[c] ?: c)
    }

    /** 拉取并解析 OPDS feed。 */
    suspend fun loadFeed(url: String): OpdsFeed = withContext(Dispatchers.IO) {
        val body = okHttpClient.newCallResponseBody {
            url(url)
            header("User-Agent", USER_AGENT)
            header("Accept", ACCEPT)
            header("Accept-Language", "zh-TW,zh;q=0.9")
        }.string()
        OpdsParser.parse(body)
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
