package io.legado.app.feature.reader.core.model

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * 连续 PDF 画布的纯几何：整份文档是一列同宽页面，共享缩放与上下/左右滚动位置。
 * [bounds] 是去掉阅读避让后的安全显示区，页面展示宽度基准等于 [Rect.width]。
 */
object PdfContinuousGeometry {

    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 6f
    const val DOUBLE_TAP_ZOOM = 2.5f
    const val DEFAULT_PAGE_ASPECT = 1.4142135f
    const val PAGE_GAP_PX = 2f
    const val DETAIL_OVERSCAN = 0.15f
    /** Pages prefetched on each side of the visible range to hide render latency. */
    const val PREFETCH_EXTRA_PAGES = 3
    /** A light flick should still coast a useful distance: amplify raw lift velocity. */
    const val FLING_VELOCITY_GAIN = 1.8f
    /** Minimum coast start speed for a real drag release, in px/s. */
    const val MIN_FLING_SPEED = 1100f
    /** Upper bound on amplified coast speed, in px/s. */
    const val MAX_FLING_SPEED = 12000f
    /** Reading focus line: 25% into the viewport from the content top edge. */
    const val READING_LINE_FRACTION = 0.25f

    data class Layout(
        val tops: FloatArray,
        val heights: FloatArray,
        val totalHeight: Float,
    ) {
        val pageCount: Int get() = tops.size

        companion object {
            val EMPTY = Layout(FloatArray(0), FloatArray(0), 0f)
        }
    }

    data class VerticalAnchor(
        val pageIndex: Int,
        val pageFraction: Float,
    )

    fun layout(aspects: FloatArray, baseWidth: Float, gap: Float = PAGE_GAP_PX): Layout {
        if (aspects.isEmpty() || baseWidth <= 0f) return Layout.EMPTY
        val n = aspects.size
        val tops = FloatArray(n)
        val heights = FloatArray(n)
        var y = 0f
        for (i in 0 until n) {
            val aspect = aspects[i].takeIf { it.isFinite() && it > 0.01f }
                ?: DEFAULT_PAGE_ASPECT
            val height = aspect * baseWidth
            tops[i] = y
            heights[i] = height
            y += height
            if (i < n - 1) y += gap
        }
        return Layout(tops, heights, y)
    }

    fun maxScroll(zoom: Float, layout: Layout, bounds: Rect): Offset {
        if (bounds.width <= 0f || bounds.height <= 0f || layout.pageCount == 0) return Offset.Zero
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val maxX = (bounds.width * z - bounds.width).coerceAtLeast(0f)
        val maxY = (layout.totalHeight * z - bounds.height).coerceAtLeast(0f)
        return Offset(maxX, maxY)
    }

    fun clampScroll(scroll: Offset, layout: Layout, zoom: Float, bounds: Rect): Offset {
        val max = maxScroll(zoom, layout, bounds)
        return Offset(
            scroll.x.coerceIn(0f, max.x),
            scroll.y.coerceIn(0f, max.y),
        )
    }

    /**
     * Initial coast speed after lifting the finger. A light flick yields a low raw speed
     * and otherwise dies almost immediately, so apply a small gain and a floor while
     * keeping an upper bound to avoid runaway flings.
     */
    fun flingSpeed(rawSpeed: Float): Float {
        if (!rawSpeed.isFinite() || rawSpeed <= 1f) return 0f
        return (rawSpeed * FLING_VELOCITY_GAIN).coerceIn(MIN_FLING_SPEED, MAX_FLING_SPEED)
    }

    /** Screen position of the page column's top-left corner; centered when it fits the axis. */
    private fun contentOrigin(
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): Offset {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val contentWidth = bounds.width * z
        val contentHeight = layout.totalHeight * z
        val x = if (contentWidth <= bounds.width) {
            bounds.left + (bounds.width - contentWidth) / 2f
        } else {
            bounds.left - scroll.x
        }
        val y = if (contentHeight <= bounds.height) {
            bounds.top + (bounds.height - contentHeight) / 2f
        } else {
            bounds.top - scroll.y
        }
        return Offset(x, y)
    }

    fun pageScreenRect(
        pageIndex: Int,
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): Rect {
        if (pageIndex !in 0 until layout.pageCount || bounds.width <= 0f || bounds.height <= 0f) {
            return Rect.Zero
        }
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val origin = contentOrigin(layout, z, scroll, bounds)
        val pageWidth = bounds.width * z
        val top = origin.y + layout.tops[pageIndex] * z
        val bottom = origin.y + (layout.tops[pageIndex] + layout.heights[pageIndex]) * z
        return Rect(origin.x, top, origin.x + pageWidth, bottom)
    }

    /** Point on the page column (in zoom-1 base pixels) under a screen point. */
    fun basePointAt(
        screenPoint: Offset,
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): Offset {
        if (bounds.width <= 0f || bounds.height <= 0f) return Offset.Zero
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val origin = contentOrigin(layout, z, scroll, bounds)
        return Offset((screenPoint.x - origin.x) / z, (screenPoint.y - origin.y) / z)
    }

    /** Scroll that puts [basePoint] under [screenPoint] at [zoom], clamped to the document. */
    fun scrollToPlaceBasePoint(
        basePoint: Offset,
        screenPoint: Offset,
        layout: Layout,
        zoom: Float,
        bounds: Rect,
    ): Offset {
        if (bounds.width <= 0f || bounds.height <= 0f || layout.pageCount == 0) return Offset.Zero
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val max = maxScroll(z, layout, bounds)
        val x = if (max.x <= 0f) 0f else bounds.left + basePoint.x * z - screenPoint.x
        val y = if (max.y <= 0f) 0f else bounds.top + basePoint.y * z - screenPoint.y
        return clampScroll(Offset(x, y), layout, z, bounds)
    }

    /**
     * Apply a pinch gesture: the page point under the previous centroid is placed under the
     * current [centroid], while [zoomChange] scales around it.
     */
    fun transformGesture(
        layout: Layout,
        bounds: Rect,
        zoom: Float,
        scroll: Offset,
        zoomChange: Float,
        panChange: Offset,
        centroid: Offset,
    ): Pair<Float, Offset> {
        val oldZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val safeZoomChange = zoomChange.takeIf { it.isFinite() && it > 0f } ?: 1f
        val newZoom = (oldZoom * safeZoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) {
            return newZoom to scroll
        }
        val previousCentroid = centroid - panChange
        val basePoint = basePointAt(previousCentroid, layout, oldZoom, scroll, bounds)
        val newScroll = scrollToPlaceBasePoint(basePoint, centroid, layout, newZoom, bounds)
        return newZoom to newScroll
    }

    fun zoomTo(
        layout: Layout,
        bounds: Rect,
        zoom: Float,
        scroll: Offset,
        targetZoom: Float,
        anchorScreen: Offset,
    ): Pair<Float, Offset> {
        val newZoom = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) {
            return newZoom to scroll
        }
        val basePoint = basePointAt(anchorScreen, layout, zoom, scroll, bounds)
        return newZoom to scrollToPlaceBasePoint(basePoint, anchorScreen, layout, newZoom, bounds)
    }

    /** Visible page range inside [bounds], optionally widened for prefetch. */
    fun visiblePages(
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
        extraPages: Int = 0,
    ): IntRange {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) return IntRange.EMPTY
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val origin = contentOrigin(layout, z, scroll, bounds)
        val viewTopBase = (bounds.top - origin.y) / z
        val viewBottomBase = (bounds.bottom - origin.y) / z
        var first = 0
        while (first < layout.pageCount &&
            layout.tops[first] + layout.heights[first] <= viewTopBase
        ) {
            first++
        }
        var last = layout.pageCount - 1
        while (last >= 0 && layout.tops[last] >= viewBottomBase) {
            last--
        }
        if (first > last) return IntRange.EMPTY
        val from = (first - extraPages.coerceAtLeast(0)).coerceAtLeast(0)
        val to = (last + extraPages.coerceAtLeast(0)).coerceAtMost(layout.pageCount - 1)
        return from..to
    }

    /**
     * Missing pages in the prefetch window ordered for rendering:
     * visible pages first, then nearest to the current reading page. Cached pages are
     * excluded. A stable render loop can call this after every finished page so rapid
     * scrolling changes the target instead of cancelling the page already being drawn.
     */
    fun prefetchCandidates(
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
        cached: Set<Int>,
        extraPages: Int = PREFETCH_EXTRA_PAGES,
        direction: Int = 0,
    ): List<Int> {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) {
            return emptyList()
        }
        val visible = visiblePages(layout, zoom, scroll, bounds)
        val window = visiblePages(layout, zoom, scroll, bounds, extraPages = extraPages)
        if (window.isEmpty()) return emptyList()
        val focus = currentPage(layout, zoom, scroll, bounds) ?: visible.firstOrNull() ?: 0
        // Pages already in the viewport must finish before any off-screen prefetch. Put
        // the page entering from the movement edge first inside that visible set (top
        // edge while the content moves down, bottom edge while it moves up). Only then
        // schedule pages just beyond the viewport, direction of travel first.
        return window.filter { it !in cached }.sortedWith(
            compareBy<Int>(
                { if (it in visible) 0 else 1 },
                {
                    when {
                        it !in visible -> 0
                        direction > 0 -> -it
                        direction < 0 -> it
                        else -> kotlin.math.abs(it - focus)
                    }
                },
                {
                    when {
                        it in visible -> 0
                        direction > 0 && it > visible.last -> 0
                        direction < 0 && it < visible.first -> 0
                        else -> 1
                    }
                },
                { kotlin.math.abs(it - focus) },
                { it },
            )
        )
    }

    /** Page containing or nearest to a screen point; gaps resolve to the closer page. */
    fun pageAtScreenPoint(
        screenPoint: Offset,
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): Int? {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) return null
        val basePoint = basePointAt(screenPoint, layout, zoom, scroll, bounds)
        val y = basePoint.y
        if (y <= 0f) return 0
        if (y >= layout.totalHeight) return layout.pageCount - 1
        var low = 0
        var high = layout.pageCount - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (layout.tops[mid] <= y) low = mid else high = mid - 1
        }
        val index = low
        val bottom = layout.tops[index] + layout.heights[index]
        val next = index + 1
        if (y > bottom && next < layout.pageCount) {
            val distanceAbove = y - bottom
            val distanceBelow = layout.tops[next] - y
            if (distanceBelow < distanceAbove) return next
        }
        return index
    }

    fun centerPage(
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): Int? = pageAtScreenPoint(bounds.center, layout, zoom, scroll, bounds)

    /**
     * Current reading page during continuous scrolling. It tracks the page under a
     * reading line slightly above the viewport center, avoiding rapid flicker around page
     * gaps. At the document's top/bottom bounds the first/last visible page wins so
     * restoring a short first/last page stays on it even when it cannot fill the viewport.
     */
    fun currentPage(
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): Int? {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) return null
        val visible = visiblePages(layout, zoom, scroll, bounds)
        if (visible.isEmpty()) return null
        val max = maxScroll(zoom, layout, bounds)
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (max.y > 0.5f && scroll.y >= max.y - 0.5f) return visible.last
        val lineY = bounds.top + bounds.height * READING_LINE_FRACTION
        val page = pageAtScreenPoint(
            Offset(bounds.center.x, lineY), layout, z, scroll, bounds,
        ) ?: return visible.first
        return page.coerceIn(visible.first, visible.last)
    }

    fun verticalAnchorAt(
        screenY: Float,
        layout: Layout,
        zoom: Float,
        scroll: Offset,
        bounds: Rect,
    ): VerticalAnchor? {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) return null
        val page = pageAtScreenPoint(
            Offset(bounds.center.x, screenY), layout, zoom, scroll, bounds,
        ) ?: return null
        val base = basePointAt(Offset(bounds.center.x, screenY), layout, zoom, scroll, bounds)
        val top = layout.tops[page]
        val height = layout.heights[page].coerceAtLeast(1f)
        return VerticalAnchor(page, ((base.y - top) / height).coerceIn(0f, 1f))
    }

    fun scrollForVerticalAnchor(
        anchor: VerticalAnchor,
        screenY: Float,
        layout: Layout,
        zoom: Float,
        bounds: Rect,
        preservedScrollX: Float,
    ): Offset {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) return Offset.Zero
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val page = anchor.pageIndex.coerceIn(0, layout.pageCount - 1)
        val baseY = layout.tops[page] + layout.heights[page] * anchor.pageFraction
        val max = maxScroll(z, layout, bounds)
        val y = if (max.y <= 0f) 0f else bounds.top + baseY * z - screenY
        return clampScroll(Offset(preservedScrollX, y), layout, z, bounds)
    }

    fun scrollForPageTop(
        pageIndex: Int,
        layout: Layout,
        zoom: Float,
        bounds: Rect,
        centerHorizontally: Boolean = true,
    ): Offset {
        if (layout.pageCount == 0 || bounds.width <= 0f || bounds.height <= 0f) return Offset.Zero
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val max = maxScroll(z, layout, bounds)
        val page = pageIndex.coerceIn(0, layout.pageCount - 1)
        val y = if (max.y <= 0f) 0f else (layout.tops[page] * z).coerceIn(0f, max.y)
        val x = if (centerHorizontally) max.x / 2f else 0f
        return Offset(x, y)
    }

    fun contentBounds(viewport: Size, left: Int, top: Int, right: Int, bottom: Int): Rect =
        PdfZoomGeometry.contentBounds(viewport, left, top, right, bottom)
}
