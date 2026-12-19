package io.legado.app.ui.widget.image

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import io.legado.app.feature.reader.core.layout.ChineseLineBreaker
import kotlin.math.floor

/**
 * 中文两端对齐文本视图——严格照阅读器主窗算法实现：
 * 1) 按 \n 分段，每段用 [ChineseLineBreaker] 断行（含中文标点避头尾）；
 * 2) 每行把剩余宽度均摊到字间距 justifyGap（末行不拉伸）；
 * 3) 用 drawTextRun 整行绘制，Paint.letterSpacing = gap/textSize（em 单位），
 *    并用 minikinLetterSpacingPx 兼容低版本，从而与阅读器主窗完全一致。
 * 段首缩进（　　）由原文自带，作为普通字素参与排版。滚动交给外层容器。
 */
class JustifiedTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
        isLinearText = false
    }
    private var textColor = Color.WHITE
    private var fontSizePx = 48f
    private var lineHeightPx = 64f
    private var curTypeface: Typeface? = null

    private data class Line(
        val text: String,
        val baseline: Float,
        val startLeft: Float,
        val gapPx: Float,
        /** Range of visible characters in the source text passed to [setContent]. */
        val sourceStart: Int,
        val sourceEnd: Int,
    )
    private var lines = listOf<Line>()
    private var totalLines = 0
    private var lastText: String? = null

    fun setContent(text: String, color: Int, sizePx: Float, typeface: Typeface? = null) {
        // 面板其它状态（滑块拖动、配色等）重组时 AndroidView.update 会重复调用这里；
        // 内容/字号/字体没变就不必重新断行与映射。
        if (lastText == text && textColor == color &&
            fontSizePx == sizePx && curTypeface == typeface
        ) return
        lastText = text
        textColor = color
        fontSizePx = sizePx
        curTypeface = typeface
        paint.color = color
        paint.textSize = sizePx
        paint.typeface = typeface
        lineHeightPx = sizePx * 1.3f
        rebuild(text)
    }

    fun contentHeight(): Int = (totalLines * lineHeightPx).toInt() + paddingTop + paddingBottom

    /**
     * Y offset (relative to this view) of the line containing [index] in the source text
     * passed to [setContent]. The rendered lines drop line breaks and insert the paragraph
     * indent, so a character-count ratio drifts from the real scroll position; this mapping
     * lets search results jump to the actual line.
     */
    fun yForTextIndex(index: Int): Float? {
        if (lines.isEmpty()) return null
        var low = 0
        var high = lines.size - 1
        var match = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val line = lines[mid]
            when {
                index < line.sourceStart -> high = mid - 1
                index >= line.sourceEnd -> low = mid + 1
                else -> {
                    match = mid
                    break
                }
            }
        }
        val target = if (match >= 0) {
            lines[match]
        } else {
            // The index sits in whitespace the renderer dropped; use the closest line.
            var nearest = lines[0]
            var best = kotlin.math.abs(nearest.sourceStart - index)
            for (line in lines) {
                val distance = kotlin.math.abs(line.sourceStart - index)
                if (distance < best) {
                    best = distance
                    nearest = line
                }
            }
            nearest
        }
        return target.baseline - fontSizePx
    }

    /** 与主窗一致：Android 10 及更早非 linearText 下 Minikin 把字距取整 */
    private fun minikinLetterSpacingPx(gapPx: Float): Float =
        if (Build.VERSION.SDK_INT >= 30 || paint.isLinearText) gapPx
        else if (gapPx < 0f) -floor(-gapPx + 0.5f) else floor(gapPx + 0.5f)

    private fun minikinLeadingHalfSpacingPx(gapPx: Float): Float {
        val s = minikinLetterSpacingPx(gapPx)
        return if (Build.VERSION.SDK_INT >= 30 || paint.isLinearText) s / 2f else floor(s / 2f)
    }

    private fun rebuild(text: String) {
        val available = ((if (width > 0) width else resources.displayMetrics.widthPixels)
                - paddingLeft - paddingRight).coerceAtLeast(1)
        val out = mutableListOf<Line>()
        var lineIndex = 0
        // Map each character of the flattened text back to its source index: rendering drops
        // line breaks and inserts the paragraph indent itself, so search positions cannot be
        // translated by a plain character ratio.
        val rawBuilder = StringBuilder(text.length)
        val rawSource = IntArray(text.length)
        var rawLength = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\r' || ch == '\n') continue
            rawBuilder.append(ch)
            rawSource[rawLength++] = i
        }
        val raw = rawBuilder.toString()
        // legado 把 EPUB 的 <p> 转成“　　”：既作段落分隔、又作段首缩进。
        // 按“　　”切段，每段首补回“　　”以实现中文段首缩进两格。
        val paragraphRanges = ArrayList<IntRange>()
        var cursor = 0
        while (cursor <= raw.length) {
            val delimiter = raw.indexOf("　　", cursor)
            if (delimiter < 0) {
                if (cursor < raw.length) paragraphRanges += cursor until raw.length
                break
            }
            if (cursor < delimiter) paragraphRanges += cursor until delimiter
            cursor = delimiter + 2
        }
        val paragraphs = paragraphRanges.filter { raw.substring(it).isNotBlank() }
        paragraphs.forEachIndexed { pIndex, range ->
            val paragraph = raw.substring(range)
            val trimmed = paragraph.trim()
            val clean = ("　　" + trimmed).trimEnd()
            if (clean.isNotEmpty()) {
                val trimmedOffset = paragraph.indexOf(trimmed)
                val cleanToSource = IntArray(clean.length) { idx ->
                    val inTrimmed = idx - 2
                    if (inTrimmed < 0 || inTrimmed >= trimmed.length) {
                        -1
                    } else {
                        val rawIndex = range.first + trimmedOffset + inTrimmed
                        if (rawIndex in 0 until rawLength) rawSource[rawIndex] else -1
                    }
                }
                // 拆字素并测宽
                val clusters = ArrayList<String>()
                val clusterStarts = ArrayList<Int>()
                var ci = 0
                while (ci < clean.length) {
                    val cp = clean.codePointAt(ci)
                    val n = Character.charCount(cp)
                    clusterStarts += ci
                    clusters += clean.substring(ci, ci + n)
                    ci += n
                }
                val widths = FloatArray(clusters.size) { paint.measureText(clusters[it]) }
                val breaker = ChineseLineBreaker(
                    clusters = clusters,
                    widthsPx = widths,
                    indentCharacters = 0,
                    widthPx = available,
                    ideographWidthPx = widths.maxOrNull() ?: fontSizePx,
                    letterSpacingPx = 0f,
                    firstLineWidthPx = available,
                )
                val starts = breaker.lineStarts
                val lineCount = starts.size - 1
                for (li in 0 until lineCount) {
                    val from = starts[li]
                    val to = starts[li + 1]
                    val isLast = li == lineCount - 1
                    val natural = (from until to).sumOf { widths[it].toDouble() }.toFloat()
                    // 可拉伸的缝隙数 = 字数 - 1（段首缩进的两个全角空格也算字，照主窗处理）
                    val gaps = (to - from - 1).coerceAtLeast(0)
                    val gapPx = if (!isLast && gaps > 0) {
                        ((available - natural) / gaps).coerceAtLeast(0f)
                    } else 0f
                    val lineText = clusters.subList(from, to).joinToString("")
                    val baseline = paddingTop + fontSizePx + lineIndex * lineHeightPx
                    val startLeft = paddingLeft.toFloat() - minikinLeadingHalfSpacingPx(gapPx)
                    val firstChar = clusterStarts[from]
                    val lastCharExclusive =
                        if (to < clusterStarts.size) clusterStarts[to] else clean.length
                    var sourceStart = -1
                    var sourceEnd = -1
                    for (k in firstChar until lastCharExclusive) {
                        val source = cleanToSource[k]
                        if (source >= 0) {
                            if (sourceStart < 0) sourceStart = source
                            sourceEnd = source + 1
                        }
                    }
                    if (sourceStart < 0) {
                        // Only the synthetic indent landed on this line; keep ranges ordered.
                        val fallback =
                            if (range.first in 0 until rawLength) rawSource[range.first] else 0
                        sourceStart = fallback
                        sourceEnd = fallback + 1
                    }
                    out += Line(
                        text = lineText,
                        baseline = baseline,
                        startLeft = startLeft,
                        gapPx = gapPx,
                        sourceStart = sourceStart,
                        sourceEnd = sourceEnd,
                    )
                    lineIndex++
                }
            }
            if (pIndex < paragraphs.lastIndex) lineIndex++ // 段间空一行
        }
        lines = out
        totalLines = lineIndex
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), contentHeight().coerceAtLeast(1))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        lastText?.let { rebuild(it) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.color = textColor
        paint.textSize = fontSizePx
        paint.typeface = curTypeface
        paint.isLinearText = false
        if (Build.VERSION.SDK_INT >= 35) {
            // 与阅读器一致：drawTextRun 保留两端半字距，不继承新版裁剪标记
            @Suppress("WrongConstant")
            paint.flags = paint.flags and (Paint.TEXT_RUN_FLAG_LEFT_EDGE or Paint.TEXT_RUN_FLAG_RIGHT_EDGE).inv()
        }
        for (line in lines) {
            // Paint.letterSpacing 单位是 em（相对字高），与主窗 configureMergedRun 一致
            paint.letterSpacing = if (Build.VERSION.SDK_INT >= 28) {
                minikinLetterSpacingPx(line.gapPx) / fontSizePx
            } else 0f
            canvas.drawTextRun(
                line.text, 0, line.text.length, 0, line.text.length,
                line.startLeft, line.baseline, false, paint,
            )
        }
        if (Build.VERSION.SDK_INT >= 28) paint.letterSpacing = 0f
    }
}
