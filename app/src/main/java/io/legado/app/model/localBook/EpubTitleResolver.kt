package io.legado.app.model.localBook

import org.jsoup.Jsoup

private val uuidLike = Regex(
    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)

/**
 * 选择可用于书架展示的 EPUB 书名。
 *
 * 某些由排版/转换工具生成的 EPUB 会把随机 UUID 写进 `dc:title`，直接展示就是一串
 * 没有意义的标识。优先取第一个非空且不是 UUID 的 metadata 标题；全部不可用时回退到
 * 文件名（去掉不区分大小写的 `.epub` 后缀）。
 */
internal fun resolveEpubBookTitle(
    metadataTitles: List<String?>,
    originName: String,
): String {
    val validTitle = metadataTitles.asSequence()
        .mapNotNull { raw -> raw?.let { Jsoup.parse(it).text().trim() } }
        .firstOrNull { it.isNotEmpty() && !uuidLike.matches(it) }
    if (validTitle != null) return validTitle

    return originName
        .replace(Regex("(?i)\\.epub$"), "")
        .trim()
        .ifEmpty { originName.trim() }
}
