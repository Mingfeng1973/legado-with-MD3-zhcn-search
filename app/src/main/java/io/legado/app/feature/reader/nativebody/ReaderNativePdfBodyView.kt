package io.legado.app.feature.reader.nativebody

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.legado.app.feature.reader.core.model.PdfContinuousGeometry
import kotlin.math.roundToInt

internal data class ReaderNativePdfTile(
    val bitmap: Bitmap,
    val pageIndex: Int,
    val region: Rect,
    val widthPx: Float,
)

/**
 * Native draw and raw-touch host for the continuous PDF body.
 *
 * The View deliberately does not own the PDF renderer, page bitmaps or the reader
 * position. The Compose host remains the single owner of those resources; this View
 * only paints the current viewport and forwards MotionEvents into the shared native
 * gesture runtime. Fixed Compose chrome (menus, lock button, HUD) stays above it.
 */
internal class ReaderNativePdfBodyView(context: Context) : View(context) {

    private var layoutProvider: (() -> PdfContinuousGeometry.Layout)? = null
    private var boundsProvider: (() -> Rect)? = null
    private var zoomProvider: (() -> Float)? = null
    private var scrollProvider: (() -> Offset)? = null
    private var cacheWidthProvider: (() -> Float)? = null
    private var pageBitmapProvider: ((Int) -> Bitmap?)? = null
    private var detailTileProvider: (() -> ReaderNativePdfTile?)? = null
    private var gestureHandler: ReaderNativeBodyGestureHandler? = null
    private var backgroundColor = Color.BLACK

    private val pagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val detailPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val placeholderPaint = Paint().apply {
        color = Color.rgb(242, 242, 242)
        style = Paint.Style.FILL
    }
    private val pageDst = RectF()
    private val detailDst = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setBackgroundColor(backgroundColor)
    }

    fun setDrawProviders(
        layoutProvider: () -> PdfContinuousGeometry.Layout,
        boundsProvider: () -> Rect,
        zoomProvider: () -> Float,
        scrollProvider: () -> Offset,
        cacheWidthProvider: () -> Float,
        pageBitmapProvider: (Int) -> Bitmap?,
        detailTileProvider: () -> ReaderNativePdfTile?,
    ) {
        this.layoutProvider = layoutProvider
        this.boundsProvider = boundsProvider
        this.zoomProvider = zoomProvider
        this.scrollProvider = scrollProvider
        this.cacheWidthProvider = cacheWidthProvider
        this.pageBitmapProvider = pageBitmapProvider
        this.detailTileProvider = detailTileProvider
        invalidate()
    }

    fun setGestureHandler(handler: ReaderNativeBodyGestureHandler?) {
        gestureHandler = handler
        isClickable = handler != null
    }

    fun setBodyBackgroundColor(color: Int) {
        if (backgroundColor == color) return
        backgroundColor = color
        setBackgroundColor(color)
        invalidate()
    }

    fun release() {
        gestureHandler = null
        isClickable = false
        layoutProvider = null
        boundsProvider = null
        zoomProvider = null
        scrollProvider = null
        cacheWidthProvider = null
        pageBitmapProvider = null
        detailTileProvider = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handler = gestureHandler ?: return super.onTouchEvent(event)
        return handler.onTouchEvent(event, width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val layout = layoutProvider?.invoke() ?: return
        if (layout.pageCount == 0) return
        val bounds = boundsProvider?.invoke() ?: return
        if (bounds.width <= 0f || bounds.height <= 0f) return
        val zoom = zoomProvider?.invoke() ?: 1f
        val scroll = scrollProvider?.invoke() ?: Offset.Zero
        val cacheWidth = cacheWidthProvider?.invoke() ?: 0f

        if (cacheWidth == bounds.width) {
            val visible = PdfContinuousGeometry.visiblePages(
                layout = layout,
                zoom = zoom,
                scroll = scroll,
                bounds = bounds,
                extraPages = 1,
            )
            if (!visible.isEmpty()) {
                for (index in visible) {
                    val rect = PdfContinuousGeometry.pageScreenRect(
                        pageIndex = index,
                        layout = layout,
                        zoom = zoom,
                        scroll = scroll,
                        bounds = bounds,
                    )
                    if (rect.width <= 0f || rect.height <= 0f) continue
                    val left = rect.left.roundToInt()
                    val top = rect.top.roundToInt()
                    val right = rect.right.roundToInt().coerceAtLeast(left + 1)
                    val bottom = rect.bottom.roundToInt().coerceAtLeast(top + 1)
                    pageDst.set(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
                    val bitmap = pageBitmapProvider?.invoke(index)
                    if (bitmap != null && !bitmap.isRecycled) {
                        canvas.drawBitmap(bitmap, null, pageDst, pagePaint)
                    } else {
                        // Keep the known page rectangle opaque while its first preview renders.
                        canvas.drawRect(pageDst, placeholderPaint)
                    }
                }
            }
        }

        val tile = detailTileProvider?.invoke() ?: return
        if (tile.bitmap.isRecycled || tile.widthPx != bounds.width) return
        val pageRect = PdfContinuousGeometry.pageScreenRect(
            pageIndex = tile.pageIndex,
            layout = layout,
            zoom = zoom,
            scroll = scroll,
            bounds = bounds,
        )
        if (pageRect.width <= 0f || pageRect.height <= 0f) return
        val left = pageRect.left + pageRect.width * tile.region.left
        val top = pageRect.top + pageRect.height * tile.region.top
        val right = pageRect.left + pageRect.width * tile.region.right
        val bottom = pageRect.top + pageRect.height * tile.region.bottom
        val leftPx = left.roundToInt()
        val topPx = top.roundToInt()
        val rightPx = right.roundToInt().coerceAtLeast(leftPx + 1)
        val bottomPx = bottom.roundToInt().coerceAtLeast(topPx + 1)
        detailDst.set(leftPx.toFloat(), topPx.toFloat(), rightPx.toFloat(), bottomPx.toFloat())
        canvas.drawBitmap(tile.bitmap, null, detailDst, detailPaint)
    }
}
