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
import kotlin.math.floor

/**
 * 中文两端对齐文本视图（按阅读器主窗同款算法）：
 * 1) 用 [ChineseLineBreaker] 断行（含中文标点避头尾）；
 * 2) 每行把剩余宽度均摊到字间距（与阅读器 justifyGap 一致）；
 * 3) 逐字 drawText 绘制，x 按「字宽 + 字距」推进——不依赖 Paint.letterSpacing，
 *    避免 Minikin 取整/裁剪导致字距错乱（这是上一版翻车的原因）。
 *
 * 字号固定由外部传入，与主窗字号设置无关；本 View 只画文字，滚动交给外层容器。
 */
class JustifiedTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private var textColor = Color.WHITE
    private var fontSizePx = 48f
    private var lineHeightPx = 64f
    private var curTypeface: Typeface? = null

    private var clusters = listOf<String>()
    private var widths = FloatArray(0)
    private var lineStarts = IntArray(0)
    private var gaps = FloatArray(0)
    private var totalLines = 0

    fun setContent(text: String, color: Int, sizePx: Float, typeface: Typeface? = null) {
        lastText = text
        textColor = color
        fontSizePx = sizePx
        curTypeface = typeface
        paint.color = color
        paint.textSize = sizePx
        paint.typeface = typeface
        lineHeightPx = sizePx * 1.45f
        rebuild(text)
    }

    /** 供外层滚动容器计算内容高度 */
    fun contentHeight(): Int = (totalLines * lineHeightPx).toInt() + paddingTop + paddingBottom

    private fun rebuild(text: String) {
        val clean = text.replace("\r", "")
        val measured = measureClusters(clean)
        clusters = measured.first
        widths = measured.second
        if (clusters.isEmpty()) {
            lineStarts = intArrayOf()
            gaps = floatArrayOf()
            totalLines = 0
            requestLayout()
            invalidate()
            return
        }
        // 首次 setContent 时 View 尚未测量，用屏幕宽度估算，onSizeChanged 后会按实际宽度重算
        val measuredWidth = if (width > 0) width else resources.displayMetrics.widthPixels
        val available = (measuredWidth - paddingLeft - paddingRight).coerceAtLeast(1)
        val breaker = ChineseLineBreaker(
            clusters = clusters,
            widthsPx = widths,
            indentCharacters = 0,
            widthPx = available,
            ideographWidthPx = widths.maxOrNull() ?: fontSizePx,
            letterSpacingPx = 0f,
            firstLineWidthPx = available,
        )
        lineStarts = breaker.lineStarts
        // 每行算字距：末行不拉伸
        val lines = lineStarts.size
        gaps = FloatArray(lines) { 0f }
        for (i in 0 until lines - 1) {
            val from = lineStarts[i]
            val to = lineStarts[i + 1]
            val natural = (from until to).sumOf { widths[it].toDouble() }.toFloat()
            val count = (to - from).coerceAtLeast(2)
            gaps[i] = ((available - natural) / (count - 1)).coerceAtLeast(0f)
        }
        totalLines = lines - 1
        requestLayout()
        invalidate()
    }

    /** 把文本拆成「字素」，并测量每个字素宽度（代理对、组合符按一个字处理） */
    private fun measureClusters(text: String): Pair<List<String>, FloatArray> {
        val list = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val cluster = text.substring(i, i + charCount)
            list += cluster
            i += charCount
        }
        val arr = FloatArray(list.size) { paint.measureText(list[it]) }
        return list to arr
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = contentHeight().coerceAtLeast(1)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 宽度变化时按新宽度重新断行（字段已存原文则需重算；这里用最后一次文本）
        lastText?.let { rebuild(it) }
    }

    private var lastText: String? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (clusters.isEmpty() || lineStarts.size < 2) return
        paint.color = textColor
        paint.textSize = fontSizePx
        paint.typeface = curTypeface
        for (i in 0 until totalLines) {
            val from = lineStarts[i]
            val to = lineStarts[i + 1]
            var x = paddingLeft.toFloat()
            val baseline = paddingTop + fontSizePx + i * lineHeightPx
            val gap = gaps[i]
            for (j in from until to) {
                val c = clusters[j]
                canvas.drawText(c, x, baseline, paint)
                x += widths[j] + gap
            }
        }
    }
}
