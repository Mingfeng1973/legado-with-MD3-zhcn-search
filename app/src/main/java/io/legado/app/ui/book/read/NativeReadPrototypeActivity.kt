package io.legado.app.ui.book.read

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Layout
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.HtmlCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.help.fontDir
import io.legado.app.model.ReadBook
import io.legado.app.model.reader.ReaderChapterInput
import java.io.File

/**
 * 原生连续滚动验证版：把当前章节纯文本放进系统 [ScrollView] + [TextView]。
 *
 * 这一版只验证执行模型：触摸、松手、惯性和帧调度全部由 Android 滚动容器负责，
 * 不再经过 Compose 指针协程。排版只保留当前字号、行距、字体、颜色、缩进和标题，
 * 不接图片、选字、搜索、朗读和翻章；验证滚动后再把这些能力迁到原生正文层。
 */
class NativeReadPrototypeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val night = ReadStyleResolver.isNightTheme()
        var background = ReadBookConfig.previewBackgroundColor(night)
        if (background == 0) {
            background = if (night) Color.BLACK else Color.WHITE
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val input = ReadBook.readerChapterInputWindow.current
        if (input == null) {
            val message = TextView(this).apply {
                text = "当前章节还没有加载完。\n请返回正文，等页面出来后再次打开原生滚动测试。"
                setTextColor(ReadBookConfig.textColor)
                textSize = 17f
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(24), dp(24), dp(24))
                setBackgroundColor(background)
            }
            setContentView(message)
            return
        }

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(background)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(26), dp(22), dp(48))
        }
        val baseTypeface = resolveTypeface()
        val titleMode = ReadBookConfig.titleMode

        if (titleMode != 2 && input.displayTitle.isNotBlank()) {
            val titleView = TextView(this).apply {
                text = htmlOrPlain(input.displayTitle)
                setTextColor(ReadBookConfig.resolvedTitleColor)
                setTextSize(
                    TypedValue.COMPLEX_UNIT_SP,
                    ReadBookConfig.resolvedTitleSize.toFloat(),
                )
                setLineSpacing(0f, (ReadBookConfig.titleLineSpacingExtra / 10f).coerceAtLeast(1f))
                typeface = Typeface.create(baseTypeface, Typeface.BOLD)
                gravity = if (titleMode == 1) {
                    Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.START
                }
                setTextIsSelectable(false)
                setPadding(0, 0, 0, dp(18))
            }
            container.addView(
                titleView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val bodyView = TextView(this).apply {
            setTextColor(ReadBookConfig.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ReadBookConfig.textSize.toFloat())
            setLineSpacing(0f, (ReadBookConfig.lineSpacingExtra / 10f).coerceAtLeast(1f))
            letterSpacing = ReadBookConfig.letterSpacing
            typeface = baseTypeface
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
            setTextIsSelectable(false)
            setHorizontallyScrolling(false)
            includeFontPadding = false
            text = buildChapterText(input)
        }
        container.addView(
            bodyView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        scrollView.addView(container)
        setContentView(scrollView)

        // 近似落到当前章节阅读位置，避免每次从章首开始；它只是验证原型的便利定位。
        val chapterPos = ReadBook.durChapterPos
        if (chapterPos > 0) {
            scrollView.post {
                val total = bodyView.text?.length ?: 0
                val contentHeight = scrollView.getChildAt(0)?.height ?: 0
                if (total > 0 && contentHeight > 0) {
                    val y = (contentHeight.toLong() * chapterPos.coerceAtMost(total) / total).toInt()
                    scrollView.scrollTo(
                        0,
                        y.coerceIn(0, maxOf(0, contentHeight - scrollView.height)),
                    )
                }
            }
        }
    }

    private fun buildChapterText(input: ReaderChapterInput): CharSequence {
        val raw = input.content.textList.joinToString("\n")
        if (HTML_TAG.containsMatchIn(raw)) {
            val parsed = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY)
            if (parsed.isNotBlank()) return parsed
            return raw
        }
        val indent = ReadBookConfig.paragraphIndent
        return input.content.textList.joinToString("\n") { paragraph ->
            when {
                paragraph.isBlank() -> ""
                paragraph.first().isWhitespace() || indent.isEmpty() -> paragraph
                else -> indent + paragraph
            }
        }
    }

    private fun htmlOrPlain(value: String): CharSequence =
        if (HTML_TAG.containsMatchIn(value)) {
            HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_LEGACY)
        } else {
            value
        }

    private fun resolveTypeface(): Typeface {
        val configured = ReadBookConfig.textFont.trim()
        if (configured.isEmpty()) return Typeface.DEFAULT
        File(configured).takeIf { it.isFile }?.let { file ->
            runCatching { return Typeface.createFromFile(file) }
        }
        fontDir(this)?.let { dir ->
            File(dir, configured).takeIf { it.isFile }?.let { file ->
                runCatching { return Typeface.createFromFile(file) }
            }
        }
        return runCatching { Typeface.create(configured, Typeface.NORMAL) }
            .getOrDefault(Typeface.DEFAULT)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()

    private companion object {
        val HTML_TAG = Regex("<\\s*/?\\s*[a-zA-Z][^>]*>")
    }
}
