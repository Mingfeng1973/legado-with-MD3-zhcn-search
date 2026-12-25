package io.legado.app.ui.book.read

import android.app.Activity
import android.content.Intent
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
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalManga
import io.legado.app.help.book.isPdf
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.help.fontDir
import io.legado.app.model.ReadBook
import java.io.File

/**
 * 原生连续滚动验证版：把章节纯文本放进系统 [ScrollView] + [TextView]。
 *
 * 这一版验证的是执行模型：普通拖动、松手、惯性仍交给 Android ScrollView；只有到章末/章首
 * 继续向外拖动时，父层 [ChapterOverscrollLayout] 才接管那一段，复刻当前阅读器的阻尼、
 * 最大拉力和换章阈值。章节切换用后台线程通过 Legado 的章节处理链路加载，不经过 Compose
 * 指针/状态路径；旧阅读器的真实分页渲染、选字、搜索、朗读和图片仍留在旧模式里。
 */
class NativeReadPrototypeActivity : AppCompatActivity() {
    private lateinit var scrollView: ScrollView
    private lateinit var overscrollLayout: ChapterOverscrollLayout
    private lateinit var bodyView: TextView
    private var titleView: TextView? = null
    private var loader: NativeReadChapterLoader? = null
    private var chapters: List<BookChapter>? = null
    private var currentIndex = -1
    private var currentPosition = -1
    private var pendingSwitchTarget: Int? = null
    private var pendingSwitchDirection = 0
    private val chapterCache = object : LinkedHashMap<Int, NativeReadChapter>(4, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Int, NativeReadChapter>?,
        ): Boolean = size > 4
    }
    private val loadingChapters = mutableSetOf<Int>()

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
        val currentBook = ReadBook.book
        if (input == null || currentBook == null ||
            !currentBook.isLocal || currentBook.isImage || currentBook.isPdf ||
            currentBook.isLocalManga
        ) {
            showMessage(
                "当前章节还没有加载完，或者这不是本地文字书。\n" +
                    "请返回正文，等页面出来后再次打开原生滚动测试。",
                background,
            )
            return
        }
        val initialChapter = NativeReadChapter(
            index = input.chapter.index,
            title = input.displayTitle,
            body = buildNativeChapterBody(input.content.textList),
        )
        currentIndex = initialChapter.index
        chapterCache[initialChapter.index] = initialChapter

        scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.TRANSPARENT)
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

        if (titleMode != 2) {
            titleView = TextView(this).apply {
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

        bodyView = TextView(this).apply {
            setTextColor(ReadBookConfig.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ReadBookConfig.textSize.toFloat())
            setLineSpacing(0f, (ReadBookConfig.lineSpacingExtra / 10f).coerceAtLeast(1f))
            letterSpacing = ReadBookConfig.letterSpacing
            typeface = baseTypeface
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
            setTextIsSelectable(false)
            setHorizontallyScrolling(false)
            includeFontPadding = false
        }
        container.addView(
            bodyView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        scrollView.addView(container)

        overscrollLayout = ChapterOverscrollLayout(this, scrollView).apply {
            setBackgroundColor(background)
            canPullNext = { canSwitch(1) }
            canPullPrevious = { canSwitch(-1) }
            onPullReleased = { direction -> requestChapterSwitch(direction) }
        }
        setContentView(overscrollLayout)

        showChapter(
            initialChapter,
            startAtBottom = false,
            initialChapterPos = ReadBook.durChapterPos,
        )
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWithReadingResult()
            }
        })

        val currentLoader = NativeReadChapterLoader(currentBook)
        loader = currentLoader
        currentLoader.loadChapterList { result ->
            if (isFinishing || isDestroyed) return@loadChapterList
            result.onSuccess { list ->
                chapters = list
                currentPosition = list.indexOfFirst { it.index == currentIndex }
                prefetchNeighbors()
            }.onFailure {
                toast("读取章节目录失败：${it.localizedMessage ?: "未知错误"}")
            }
        }
    }

    override fun onDestroy() {
        loader?.shutdown()
        loader = null
        super.onDestroy()
    }

    private fun showChapter(
        chapter: NativeReadChapter,
        startAtBottom: Boolean = false,
        initialChapterPos: Int? = null,
    ) {
        if (isFinishing || isDestroyed) return
        overscrollLayout.resetBoundaryPull()
        currentIndex = chapter.index
        chapterCache[chapter.index] = chapter
        titleView?.apply {
            text = chapter.title
            visibility = if (chapter.title.isBlank()) View.GONE else View.VISIBLE
        }
        bodyView.text = chapter.body
        scrollView.post {
            val contentHeight = scrollView.getChildAt(0)?.height ?: 0
            val maxScroll = (contentHeight - scrollView.height).coerceAtLeast(0)
            val target = when {
                initialChapterPos != null && initialChapterPos > 0 -> {
                    val total = bodyView.text?.length ?: 0
                    if (total > 0) {
                        (contentHeight.toLong() * initialChapterPos.coerceAtMost(total) / total)
                            .toInt()
                    } else {
                        0
                    }
                }

                startAtBottom -> maxScroll
                else -> 0
            }
            scrollView.scrollTo(0, target.coerceIn(0, maxScroll))
        }
    }

    private fun canSwitch(direction: Int): Boolean {
        if (pendingSwitchTarget != null) return false
        val list = chapters ?: return false
        if (currentPosition < 0) return false
        return list.getOrNull(currentPosition + direction) != null
    }

    private fun requestChapterSwitch(direction: Int) {
        if (isFinishing || isDestroyed || pendingSwitchTarget != null) return
        val list = chapters ?: return
        if (currentPosition < 0) return
        val targetPosition = currentPosition + direction
        val targetChapter = list.getOrNull(targetPosition) ?: return
        pendingSwitchTarget = targetChapter.index
        pendingSwitchDirection = direction
        val cached = chapterCache[targetChapter.index]
        if (cached != null) {
            pendingSwitchTarget = null
            currentPosition = targetPosition
            showChapter(cached, startAtBottom = direction < 0)
            prefetchNeighbors()
            return
        }
        toast(if (direction > 0) "正在加载下一章…" else "正在加载上一章…")
        loadChapter(targetChapter)
    }

    private fun prefetchNeighbors() {
        val list = chapters ?: return
        if (currentPosition < 0) return
        list.getOrNull(currentPosition - 1)?.let(::loadChapter)
        list.getOrNull(currentPosition + 1)?.let(::loadChapter)
    }

    private fun loadChapter(chapter: BookChapter) {
        if (chapterCache.containsKey(chapter.index) || !loadingChapters.add(chapter.index)) {
            return
        }
        val currentLoader = loader
        if (currentLoader == null) {
            loadingChapters.remove(chapter.index)
            return
        }
        currentLoader.loadChapter(chapter) { result ->
            loadingChapters.remove(chapter.index)
            if (isFinishing || isDestroyed) return@loadChapter
            result.onSuccess { loaded ->
                chapterCache[chapter.index] = loaded
                if (pendingSwitchTarget == chapter.index) {
                    pendingSwitchTarget = null
                    val direction = pendingSwitchDirection
                    currentPosition = chapters?.indexOfFirst { it.index == chapter.index }
                        ?: currentPosition
                    showChapter(loaded, startAtBottom = direction < 0)
                    prefetchNeighbors()
                }
            }.onFailure {
                if (pendingSwitchTarget == chapter.index) {
                    pendingSwitchTarget = null
                    toast("加载章节失败：${it.localizedMessage ?: "未知错误"}")
                }
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun finishWithReadingResult() {
        if (isFinishing) return
        val result = Intent()
            .putExtra(EXTRA_CHAPTER_INDEX, currentIndex)
            .putExtra(EXTRA_CHAPTER_POS, currentChapterPosition())
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun currentChapterPosition(): Int {
        val total = bodyView.text?.length ?: 0
        if (total == 0) return 0
        val contentHeight = scrollView.getChildAt(0)?.height ?: 0
        val maxScroll = (contentHeight - scrollView.height).coerceAtLeast(0)
        if (maxScroll <= 0) return 0
        val fraction = (scrollView.scrollY.toFloat() / maxScroll).coerceIn(0f, 1f)
        return (fraction * total).toInt()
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

    private fun showMessage(message: String, background: Int) {
        val view = TextView(this).apply {
            text = message
            setTextColor(ReadBookConfig.textColor)
            textSize = 17f
            gravity = Gravity.CENTER
            setBackgroundColor(background)
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            v.setPadding(
                bars.left + dp(24),
                bars.top + dp(24),
                bars.right + dp(24),
                bars.bottom + dp(24),
            )
            insets
        }
        setContentView(view)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()

    companion object {
        const val EXTRA_CHAPTER_INDEX = "native_reader_chapter_index"
        const val EXTRA_CHAPTER_POS = "native_reader_chapter_pos"
    }
}
