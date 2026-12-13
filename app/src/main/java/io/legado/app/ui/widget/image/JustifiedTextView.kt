package io.legado.app.ui.widget.image

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import kotlin.math.floor

/**
 * 逐行两端对齐的中文纯文本视图。
 * 用 StaticLayout 分行，对非末行按剩余宽度计算字距（letterSpacing）拉伸，
 * 效果接近阅读器主窗的字符级两端对齐；末行保持左对齐。
 */
class JustifiedTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 48f
    }
    private var layout: StaticLayout? = null
    private var textColor = Color.WHITE
    private var textSizePx = 48f

    fun setTextContent(text: String, color: Int, sizePx: Float) {
        textColor = color
        textSizePx = sizePx
        paint.color = color
        paint.textSize = sizePx
        val w = width.coerceAtLeast(1)
        layout = buildLayout(text, w)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layout?.let { layout = buildLayout(it.text.toString(), w.coerceAtLeast(1)) }
        invalidate()
    }

    private fun buildLayout(text: String, widthPx: Int): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.35f)
            .setIncludePad(false)
        return builder.build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = layout ?: return
        val lineCount = l.lineCount
        val paint = this.paint
        paint.color = textColor
        paint.textSize = textSizePx
        paint.isLinearText = true
        val widthPx = width.toFloat()
        for (i in 0 until lineCount) {
            val start = l.getLineStart(i)
            val end = l.getLineEnd(i)
            if (start >= end) continue
            val lineText = l.text.subSequence(start, end).toString()
            val baseline = (l.getLineBaseline(i) + paddingTop).toFloat()
            val natural = paint.measureText(lineText)
            val isLast = i == lineCount - 1
            // 非末行：把剩余宽度摊到字符间距，实现两端对齐
            val gap = if (!isLast && lineText.length > 1) {
                ((widthPx - natural) / (lineText.length - 1)).coerceAtLeast(0f)
            } else 0f
            // Paint.letterSpacing 需 API 28+；低版本退化为左对齐，不拉伸
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                paint.letterSpacing = if (android.os.Build.VERSION.SDK_INT >= 30) gap else floor(gap + 0.5f)
            }
            canvas.drawText(lineText, paddingLeft.toFloat(), baseline, paint)
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) paint.letterSpacing = 0f
    }
}
