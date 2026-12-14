package io.legado.app.ui.widget.image

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import io.legado.app.feature.reader.core.layout.ChineseLineBreaker

/**
 * 中文两端对齐文本视图（按阅读器主窗同款算法），支持多段落：
 * 1) 按 \n 分段，每段用 [ChineseLineBreaker] 断行（含中文标点避头尾）；
 * 2) 每行把剩余宽度均摊到字间距（与阅读器 justifyGap 一致），末行不拉伸；
 * 3) 逐字 drawText 绘制，x 按「字宽 + 字距」推进——不依赖 Paint.letterSpacing；
 * 4) 段间留一个空行。字号与 Typeface 由外部传入，滚动交给外层容器。
 */
class JustifiedTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var textColor = Color.WHITE
    private var fontSizePx = 48f
    private var lineHeightPx = 62f
    private var curTypeface: Typeface? = null

    // 扁平绘制指令：每个元素是一个字符及其 (x, baseline)
    private data class Glyph(val text: String, val x: Float, val baseline: Float)
    private var glyphs = listOf<Glyph>()
    private var totalLines = 0
    private var lastText: String? = null

    fun setContent(text: String, color: Int, sizePx: Float, typeface: Typeface? = null) {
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

    private fun rebuild(text: String) {
        val available = ((if (width > 0) width else resources.displayMetrics.widthPixels)
                - paddingLeft - paddingRight).coerceAtLeast(1)
        val out = mutableListOf<Glyph>()
        var lineIndex = 0
        // 按换行分段；空行保留为一个空段
        val paragraphs = text.replace("\r", "").split("\n")
        paragraphs.forEachIndexed { pIndex, paragraph ->
            val clean = paragraph.trim()
            if (clean.isNotEmpty()) {
                val measured = measureClusters(clean)
                val clusters = measured.first
                val widths = measured.second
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
                    val gap = if (!isLast && to - from > 1) {
                        ((available - natural) / (to - from - 1)).coerceAtLeast(0f)
                    } else 0f
                    val baseline = paddingTop + fontSizePx + lineIndex * lineHeightPx
                    var x = paddingLeft.toFloat()
                    for (j in from until to) {
                        out += Glyph(clusters[j], x, baseline)
                        x += widths[j] + gap
                    }
                    lineIndex++
                }
            }
            // 段间空一行（最后一段后不加）
            if (pIndex < paragraphs.lastIndex) lineIndex++
        }
        glyphs = out
        totalLines = lineIndex
        requestLayout()
        invalidate()
    }

    private fun measureClusters(text: String): Pair<List<String>, FloatArray> {
        val list = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            list += text.substring(i, i + charCount)
            i += charCount
        }
        val arr = FloatArray(list.size) { paint.measureText(list[it]) }
        return list to arr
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
        for (g in glyphs) canvas.drawText(g.text, g.x, g.baseline, paint)
    }
}
