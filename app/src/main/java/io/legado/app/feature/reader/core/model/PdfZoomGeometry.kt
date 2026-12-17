package io.legado.app.feature.reader.core.model

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * PDF 页面缩放/平移的纯几何计算。页面基准矩形 [fit] 已适配内容安全区并居中；
 * [bounds] 是可显示内容的矩形（去掉系统栏/刘海避让后的区域）。
 */
object PdfZoomGeometry {

    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 4f
    const val DOUBLE_TAP_ZOOM = 2.5f
    const val PAN_RENDER_OVERSCAN = 0.2f

    fun contentBounds(viewport: Size, left: Int, top: Int, right: Int, bottom: Int): Rect {
        if (viewport.width <= 0f || viewport.height <= 0f) return Rect.Zero
        val safeLeft = left.coerceIn(0, viewport.width.toInt())
        val safeTop = top.coerceIn(0, viewport.height.toInt())
        val safeRight = (viewport.width.toInt() - right).coerceIn(safeLeft, viewport.width.toInt())
        val safeBottom = (viewport.height.toInt() - bottom).coerceIn(safeTop, viewport.height.toInt())
        val bounds = Rect(
            safeLeft.toFloat(),
            safeTop.toFloat(),
            safeRight.toFloat(),
            safeBottom.toFloat(),
        )
        return if (bounds.width <= 0f || bounds.height <= 0f) {
            Rect(0f, 0f, viewport.width, viewport.height)
        } else {
            bounds
        }
    }

    fun fitRect(pageWidth: Float, pageHeight: Float, bounds: Rect): Rect {
        if (pageWidth <= 0f || pageHeight <= 0f || bounds.width <= 0f || bounds.height <= 0f) {
            return Rect.Zero
        }
        val scale = minOf(bounds.width / pageWidth, bounds.height / pageHeight)
        val width = pageWidth * scale
        val height = pageHeight * scale
        return Rect(
            bounds.center.x - width / 2f,
            bounds.center.y - height / 2f,
            bounds.center.x + width / 2f,
            bounds.center.y + height / 2f,
        )
    }

    fun transformRect(fit: Rect, zoom: Float, pan: Offset): Rect {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val width = fit.width * z
        val height = fit.height * z
        val cx = fit.center.x + pan.x
        val cy = fit.center.y + pan.y
        return Rect(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
    }

    /** 缩放落在安全区内，不露出空白：放大后贴边，未放大时居中。 */
    fun clampPan(fit: Rect, bounds: Rect, zoom: Float, pan: Offset): Offset {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (bounds.width <= 0f || bounds.height <= 0f) return Offset.Zero
        if (z <= MIN_ZOOM + MIN_ZOOM_EPSILON) return Offset.Zero
        val scaledWidth = fit.width * z
        val scaledHeight = fit.height * z
        val cx = clampAxis(fit.center.x + pan.x, bounds.center.x, bounds.width, scaledWidth)
        val cy = clampAxis(fit.center.y + pan.y, bounds.center.y, bounds.height, scaledHeight)
        return Offset(cx - fit.center.x, cy - fit.center.y)
    }

    /**
     * Clamp a desired display center into the range where the scaled page still covers
     * [boundsExtent]. The bounds and the fitted page share the same center.
     */
    private fun clampAxis(
        desiredCenter: Float,
        boundsCenter: Float,
        boundsExtent: Float,
        scaledExtent: Float,
    ): Float {
        if (boundsExtent <= 0f) return desiredCenter
        if (scaledExtent <= boundsExtent) return boundsCenter
        val half = scaledExtent / 2f
        // Page left edge <= bounds left edge, page right edge >= bounds right edge.
        val lower = boundsCenter + boundsExtent / 2f - half
        val upper = boundsCenter - boundsExtent / 2f + half
        return desiredCenter.coerceIn(lower, upper)
    }

    /**
     * 以 [centroid] 为焦点缩放并平移：焦点下的页面内容保持不动。
     * 返回夹紧后的 zoom 与 pan。
     */
    fun zoomAround(
        fit: Rect,
        bounds: Rect,
        zoom: Float,
        pan: Offset,
        zoomChange: Float,
        panChange: Offset,
        centroid: Offset,
    ): Pair<Float, Offset> {
        val oldZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val newZoom = (oldZoom * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val ratio = newZoom / oldZoom
        var newPan = Offset(
            pan.x * ratio + (centroid.x - fit.center.x) * (1f - ratio) + panChange.x,
            pan.y * ratio + (centroid.y - fit.center.y) * (1f - ratio) + panChange.y,
        )
        if (newZoom <= MIN_ZOOM + MIN_ZOOM_EPSILON) newPan = Offset.Zero
        return newZoom to clampPan(fit, bounds, newZoom, newPan)
    }

    /** 当前可见的页面区域，以 [0,1] 归一化矩形返回；完全不可见时返回 null。 */
    fun visiblePageFraction(display: Rect, viewport: Rect): Rect? {
        val visible = visiblePageScreenRect(display, viewport) ?: return null
        return visible.toPageFraction(display)
    }

    /**
     * 当前手势结束后需要渲染的页面区域：在可见区域外预留平移缓冲，
     * 避免下一次拖动过程中新露出的区域没有位图。区域仍受整页边界约束。
     */
    fun renderPageFraction(
        display: Rect,
        viewport: Rect,
        overscan: Float = PAN_RENDER_OVERSCAN,
    ): Rect? {
        val visible = visiblePageScreenRect(display, viewport) ?: return null
        val margin = overscan.coerceAtLeast(0f)
        val expanded = Rect(
            maxOf(visible.left - visible.width * margin, display.left),
            maxOf(visible.top - visible.height * margin, display.top),
            minOf(visible.right + visible.width * margin, display.right),
            minOf(visible.bottom + visible.height * margin, display.bottom),
        )
        if (expanded.width <= 0f || expanded.height <= 0f) return null
        return expanded.toPageFraction(display)
    }

    fun visiblePageScreenRect(display: Rect, viewport: Rect): Rect? {
        if (viewport.width <= 0f || viewport.height <= 0f) return null
        val left = maxOf(display.left, viewport.left)
        val top = maxOf(display.top, viewport.top)
        val right = minOf(display.right, viewport.right)
        val bottom = minOf(display.bottom, viewport.bottom)
        if (right <= left || bottom <= top || display.width <= 0f || display.height <= 0f) return null
        return Rect(left, top, right, bottom)
    }

    private fun Rect.toPageFraction(display: Rect): Rect =
        Rect(
            left = ((left - display.left) / display.width).coerceIn(0f, 1f),
            top = ((top - display.top) / display.height).coerceIn(0f, 1f),
            right = ((right - display.left) / display.width).coerceIn(0f, 1f),
            bottom = ((bottom - display.top) / display.height).coerceIn(0f, 1f),
        )

    private const val MIN_ZOOM_EPSILON = 0.0001f
}
