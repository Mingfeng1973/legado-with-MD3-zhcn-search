package io.legado.app.ui.book.read

import android.os.Handler
import android.os.Looper
import androidx.core.text.HtmlCompat
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.localBook.LocalBook
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 原生连续阅读验证版用的章节加载器。
 *
 * 复用 Legado 的本地章节解析/替换处理，但不改动 ReadBook 的 Compose 页面窗口状态。
 * 第一版只服务本地文字书；章节列表和正文都在后台线程准备，避免卡住触摸/滚动。
 */
internal data class NativeReadChapter(
    val index: Int,
    val title: String,
    val body: CharSequence,
)

internal fun buildNativeChapterBody(textList: List<String>): CharSequence {
    val raw = textList.joinToString("\n")
    if (HTML_TAG.containsMatchIn(raw)) {
        val parsed = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY)
        if (parsed.isNotBlank()) return parsed
        return raw
    }
    val indent = ReadBookConfig.paragraphIndent
    return textList.joinToString("\n") { paragraph ->
        when {
            paragraph.isBlank() -> ""
            paragraph.first().isWhitespace() || indent.isEmpty() -> paragraph
            else -> indent + paragraph
        }
    }
}

internal class NativeReadChapterLoader(private val book: Book) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "native-read-chapter-loader").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    fun loadChapterList(onResult: (Result<List<BookChapter>>) -> Unit) {
        executor.execute {
            val result = runCatching { LocalBook.getChapterList(book).toList() }
            mainHandler.post { onResult(result) }
        }
    }

    fun loadChapter(chapter: BookChapter, onResult: (Result<NativeReadChapter>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val raw = BookHelp.getContent(book, chapter) ?: error("章节内容为空")
                val processed = ContentProcessor.get(book).getContent(
                    book = book,
                    chapter = chapter,
                    content = raw,
                    includeTitle = false,
                    paragraphIndent = null,
                    includePresentation = true,
                )
                NativeReadChapter(
                    index = chapter.index,
                    title = chapter.getDisplayTitle(chineseConverterType = 0),
                    body = buildNativeChapterBody(processed.textList),
                )
            }
            mainHandler.post { onResult(result) }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}

private val HTML_TAG = Regex("<\\s*/?\\s*[a-zA-Z][^>]*>")
