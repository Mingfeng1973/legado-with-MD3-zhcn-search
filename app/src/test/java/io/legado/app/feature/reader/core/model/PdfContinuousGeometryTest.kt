package io.legado.app.feature.reader.core.model

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfContinuousGeometryTest {

    private val bounds = Rect(0f, 0f, 1000f, 2000f)
    private val aspects = floatArrayOf(1.5f, 0.5f, 2f)
    private val layout = PdfContinuousGeometry.layout(aspects, bounds.width)

    @Test
    fun pagesShareWidthAndStackWithSmallGaps() {
        assertEquals(3, layout.pageCount)
        assertEquals(0f, layout.tops[0], 1e-3f)
        assertEquals(1500f, layout.heights[0], 1e-3f)
        assertEquals(1502f, layout.tops[1], 1e-3f)
        assertEquals(500f, layout.heights[1], 1e-3f)
        assertEquals(2004f, layout.tops[2], 1e-3f)
        assertEquals(2000f, layout.heights[2], 1e-3f)
        assertEquals(4004f, layout.totalHeight, 1e-3f)
    }

    @Test
    fun screenRectsFollowSharedZoomAndHorizontalPan() {
        val top = PdfContinuousGeometry.pageScreenRect(0, layout, 1f, Offset.Zero, bounds)
        assertEquals(Rect(0f, 0f, 1000f, 1500f), top)
        val second = PdfContinuousGeometry.pageScreenRect(1, layout, 1f, Offset.Zero, bounds)
        assertEquals(1502f, second.top, 1e-3f)
        val zoomed = PdfContinuousGeometry.pageScreenRect(
            0, layout, 2f, Offset(300f, 800f), bounds,
        )
        assertEquals(-300f, zoomed.left, 1e-3f)
        assertEquals(-800f, zoomed.top, 1e-3f)
        assertEquals(2000f, zoomed.width, 1e-3f)
        assertEquals(3000f, zoomed.height, 1e-3f)
    }

    @Test
    fun zoomOutCentersContentOnBothAxes() {
        // 最小缩放就是整页适配屏宽，不再出现比屏幕更窄的页。
        val z = PdfContinuousGeometry.MIN_ZOOM
        val page = PdfContinuousGeometry.pageScreenRect(0, layout, z, Offset.Zero, bounds)
        assertEquals(0f, page.left, 1e-3f)
        assertEquals(1000f, page.width, 1e-3f)
        assertEquals(1f, z, 1e-3f)
    }

    @Test
    fun scrollIsClampedToDocumentExtent() {
        val max = PdfContinuousGeometry.maxScroll(2f, layout, bounds)
        assertEquals(1000f, max.x, 1e-3f)
        assertEquals(6008f, max.y, 1e-3f)
        val clamped = PdfContinuousGeometry.clampScroll(Offset(5000f, -10f), layout, 2f, bounds)
        assertEquals(1000f, clamped.x, 1e-3f)
        assertEquals(0f, clamped.y, 1e-3f)
        val clampedBottom = PdfContinuousGeometry.clampScroll(Offset(-5f, 9000f), layout, 2f, bounds)
        assertEquals(0f, clampedBottom.x, 1e-3f)
        assertEquals(6008f, clampedBottom.y, 1e-3f)
        val lowZoom = PdfContinuousGeometry.clampScroll(Offset(5f, 5f), layout, 0.5f, bounds)
        assertEquals(0f, lowZoom.x, 1e-3f)
        assertEquals(5f, lowZoom.y, 1e-3f)
        assertEquals(PdfContinuousGeometry.MAX_ZOOM, 10f, 1e-3f)
    }

    @Test
    fun dragGestureMovesContentWithFinger() {
        val (zoom, scroll) = PdfContinuousGeometry.transformGesture(
            layout = layout,
            bounds = bounds,
            zoom = 1f,
            scroll = Offset.Zero,
            zoomChange = 1f,
            panChange = Offset(0f, -100f),
            centroid = Offset(500f, 1000f),
        )
        assertEquals(1f, zoom, 1e-4f)
        assertEquals(100f, scroll.y, 1e-3f)
        assertEquals(0f, scroll.x, 1e-3f)
    }

    @Test
    fun pinchKeepsPagePointUnderCentroid() {
        val centroid = Offset(300f, 800f)
        val beforeBase = PdfContinuousGeometry.basePointAt(
            centroid, layout, 1f, Offset.Zero, bounds,
        )
        val (zoom, scroll) = PdfContinuousGeometry.transformGesture(
            layout = layout,
            bounds = bounds,
            zoom = 1f,
            scroll = Offset.Zero,
            zoomChange = 2f,
            panChange = Offset.Zero,
            centroid = centroid,
        )
        assertEquals(2f, zoom, 1e-4f)
        val afterBase = PdfContinuousGeometry.basePointAt(
            centroid, layout, zoom, scroll, bounds,
        )
        assertEquals(beforeBase.x, afterBase.x, 1e-3f)
        assertEquals(beforeBase.y, afterBase.y, 1e-3f)
    }

    @Test
    fun doubleTapZoomAnchorsTapPointAndClamps() {
        val anchor = Offset(700f, 1200f)
        val beforeBase = PdfContinuousGeometry.basePointAt(
            anchor, layout, 1f, Offset.Zero, bounds,
        )
        val (zoom, scroll) = PdfContinuousGeometry.zoomTo(
            layout, bounds, 1f, Offset.Zero, 2.5f, anchor,
        )
        assertEquals(2.5f, zoom, 1e-4f)
        val afterBase = PdfContinuousGeometry.basePointAt(anchor, layout, zoom, scroll, bounds)
        assertEquals(beforeBase.x, afterBase.x, 1e-2f)
        assertEquals(beforeBase.y, afterBase.y, 1e-2f)
        assertTrue(scroll.x >= 0f && scroll.y >= 0f)
    }

    @Test
    fun visiblePagesFollowViewportAndExtraPrefetch() {
        val visible = PdfContinuousGeometry.visiblePages(layout, 1f, Offset.Zero, bounds)
        assertEquals(0..1, visible)
        val prefetch = PdfContinuousGeometry.visiblePages(layout, 1f, Offset.Zero, bounds, extraPages = 1)
        assertEquals(0..2, prefetch)
        val far = PdfContinuousGeometry.visiblePages(
            layout, 1f, Offset(0f, 2000f), bounds,
        )
        // Page 1 still peeks 2px into the viewport at this scroll, so it stays visible.
        assertEquals(1..2, far)
        val empty = PdfContinuousGeometry.visiblePages(
            layout, 1f, Offset.Zero, Rect(0f, 0f, 0f, 100f),
        )
        assertTrue(empty.isEmpty())
    }

    @Test
    fun pageHitTestingResolvesGapsToNearestPage() {
        val first = PdfContinuousGeometry.pageAtScreenPoint(
            Offset(500f, 1499f), layout, 1f, Offset.Zero, bounds,
        )
        assertEquals(0, first)
        val second = PdfContinuousGeometry.pageAtScreenPoint(
            Offset(500f, 1506f), layout, 1f, Offset.Zero, bounds,
        )
        assertEquals(1, second)
        val center = PdfContinuousGeometry.centerPage(layout, 1f, Offset.Zero, bounds)
        assertEquals(0, center)
        val lowerCenter = PdfContinuousGeometry.centerPage(layout, 1f, Offset(0f, 1000f), bounds)
        assertEquals(1, lowerCenter)
        assertNull(PdfContinuousGeometry.pageAtScreenPoint(
            Offset.Zero, layout, 1f, Offset.Zero, Rect.Zero,
        ))
    }

    @Test
    fun verticalAnchorSurvivesAspectUpdateAboveViewport() {
        val twoPages = PdfContinuousGeometry.layout(floatArrayOf(2f, 2f), 1000f)
        val scroll = Offset(0f, 2600f)
        val anchor = PdfContinuousGeometry.verticalAnchorAt(
            0f, twoPages, 1f, scroll, bounds,
        )!!
        assertEquals(1, anchor.pageIndex)
        assertTrue(anchor.pageFraction > 0f && anchor.pageFraction < 1f)

        val updated = PdfContinuousGeometry.layout(floatArrayOf(2f, 3f), 1000f)
        val restored = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor, 0f, updated, 1f, bounds, preservedScrollX = 0f,
        )
        assertEquals(2899f, restored.y, 2f)
        val base = PdfContinuousGeometry.basePointAt(Offset(500f, 0f), updated, 1f, restored, bounds)
        val fraction = (base.y - updated.tops[1]) / updated.heights[1]
        assertEquals(anchor.pageFraction, fraction, 1e-3f)
    }

    @Test
    fun scrollToPageTopPositionsRequestedPageAtTop() {
        val scroll = PdfContinuousGeometry.scrollForPageTop(2, layout, 1f, bounds)
        assertEquals(0f, scroll.x, 1e-3f)
        assertEquals(2004f, scroll.y, 1e-3f)
        val rect = PdfContinuousGeometry.pageScreenRect(2, layout, 1f, scroll, bounds)
        assertEquals(0f, rect.top, 1e-3f)
        val zoomed = PdfContinuousGeometry.scrollForPageTop(2, layout, 2f, bounds)
        assertEquals(500f, zoomed.x, 1e-3f)
        assertFalse(zoomed.y > PdfContinuousGeometry.maxScroll(2f, layout, bounds).y)
    }

    @Test
    fun contentBoundsDelegatesToSafeAreaFallback() {
        val fallback = PdfContinuousGeometry.contentBounds(Size(1080f, 1920f), 600, 0, 600, 0)
        assertEquals(Rect(0f, 0f, 1080f, 1920f), fallback)
        val safe = PdfContinuousGeometry.contentBounds(Size(1080f, 1920f), 10, 30, 20, 40)
        assertEquals(Rect(10f, 30f, 1060f, 1880f), safe)
    }
    @Test
    fun currentPageTracksReadingLineAndBounds() {
        val top = PdfContinuousGeometry.currentPage(layout, 1f, Offset.Zero, bounds)
        assertEquals(0, top)
        val middle = PdfContinuousGeometry.currentPage(
            layout, 1f, Offset(0f, 1252f), bounds,
        )
        assertEquals(1, middle)
        val bottom = PdfContinuousGeometry.currentPage(
            layout, 1f, PdfContinuousGeometry.maxScroll(1f, layout, bounds), bounds,
        )
        assertEquals(2, bottom)
        assertNull(PdfContinuousGeometry.currentPage(layout, 1f, Offset.Zero, Rect.Zero))
    }

    @Test
    fun anchorToPageMiddleOnReadingLineReportsThatPage() {
        val lineY = bounds.top + bounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val scroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(1, 0.5f),
            screenY = lineY,
            layout = layout,
            zoom = 1f,
            bounds = bounds,
            preservedScrollX = 0f,
        )
        assertEquals(1252f, scroll.y, 1e-3f)
        assertEquals(1, PdfContinuousGeometry.currentPage(layout, 1f, scroll, bounds))
        val first = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(0, 0.5f),
            screenY = lineY,
            layout = layout,
            zoom = 1f,
            bounds = bounds,
            preservedScrollX = 0f,
        )
        assertEquals(250f, first.y, 1e-3f)
        assertEquals(0, PdfContinuousGeometry.currentPage(layout, 1f, first, bounds))
        val last = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(2, 0.5f),
            screenY = lineY,
            layout = layout,
            zoom = 1f,
            bounds = bounds,
            preservedScrollX = 0f,
        )
        assertEquals(2, PdfContinuousGeometry.currentPage(layout, 1f, last, bounds))
    }

    @Test
    fun neighborPageTargetsStayWithinDocument() {
        val next = PdfContinuousGeometry.scrollForPageTop(1, layout, 1f, bounds)
        assertEquals(1502f, next.y, 1e-3f)
        val previous = PdfContinuousGeometry.scrollForPageTop(0, layout, 1f, bounds)
        assertEquals(0f, previous.y, 1e-3f)
        val last = PdfContinuousGeometry.scrollForPageTop(2, layout, 1f, bounds)
        val atLast = PdfContinuousGeometry.currentPage(layout, 1f, last, bounds)
        assertEquals(layout.pageCount - 1, atLast)
        assertEquals(layout.pageCount - 1, PdfContinuousGeometry.pageAtScreenPoint(
            Offset(500f, 1000f), layout, 1f, last, bounds,
        ))
    }

    @Test
    fun rotationPreservesPageFractionAtReadingLine() {
        val oldBounds = Rect(0f, 0f, 800f, 1600f)
        val newBounds = Rect(0f, 0f, 1600f, 800f)
        val oldLayout = PdfContinuousGeometry.layout(floatArrayOf(1.5f, 1.5f, 1.5f), oldBounds.width)
        val newLayout = PdfContinuousGeometry.layout(floatArrayOf(1.5f, 1.5f, 1.5f), newBounds.width)
        val oldLineY = oldBounds.top + oldBounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val oldScroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(1, 0.4f),
            screenY = oldLineY,
            layout = oldLayout,
            zoom = 1f,
            bounds = oldBounds,
            preservedScrollX = 0f,
        )
        val anchor = PdfContinuousGeometry.verticalAnchorAt(
            oldLineY, oldLayout, 1f, oldScroll, oldBounds,
        )!!
        val newLineY = newBounds.top + newBounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val newScroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = anchor,
            screenY = newLineY,
            layout = newLayout,
            zoom = 1f,
            bounds = newBounds,
            preservedScrollX = 0f,
        )
        val restored = PdfContinuousGeometry.verticalAnchorAt(
            newLineY, newLayout, 1f, newScroll, newBounds,
        )!!
        assertEquals(1, restored.pageIndex)
        assertEquals(0.4f, restored.pageFraction, 1e-3f)
        assertEquals(1, PdfContinuousGeometry.currentPage(newLayout, 1f, newScroll, newBounds))
    }

    @Test
    fun doubleTapZoomIsThreeTimesForReadableDetail() {
        assertEquals(3f, PdfContinuousGeometry.DOUBLE_TAP_ZOOM, 1e-3f)
    }

    @Test
    fun minimumZoomNeverMakesPageNarrowerThanViewport() {
        val rect = PdfContinuousGeometry.pageScreenRect(
            0, layout, PdfContinuousGeometry.MIN_ZOOM, Offset.Zero, bounds,
        )
        assertEquals(bounds.width, rect.width, 1e-3f)
        assertEquals(PdfContinuousGeometry.MAX_ZOOM, 10f, 1e-3f)
        assertTrue(PdfContinuousGeometry.MAX_ZOOM > PdfContinuousGeometry.DOUBLE_TAP_ZOOM)
    }

    @Test
    fun prefetchCandidatesPreferVisibleThenNearestAndSkipCached() {
        val top = PdfContinuousGeometry.prefetchCandidates(
            layout, 1f, Offset.Zero, bounds, cached = emptySet(),
        )
        assertEquals(listOf(0, 1, 2), top)
        val afterFirst = PdfContinuousGeometry.prefetchCandidates(
            layout, 1f, Offset.Zero, bounds, cached = setOf(0),
        )
        assertEquals(listOf(1, 2), afterFirst)
        val lower = PdfContinuousGeometry.prefetchCandidates(
            layout, 1f, Offset(0f, 1700f), bounds, cached = emptySet(),
        )
        assertTrue(lower.indexOf(1) < lower.indexOf(0))
        assertTrue(PdfContinuousGeometry.prefetchCandidates(
            layout, 1f, Offset.Zero, Rect.Zero, cached = emptySet(),
        ).isEmpty())
    }

    @Test
    fun prefetchCandidatesPreferTheDirectionOfTravel() {
        val five = PdfContinuousGeometry.layout(floatArrayOf(1.5f, 1.5f, 1.5f, 1.5f, 1.5f), 1000f)
        val scroll = PdfContinuousGeometry.scrollForPageTop(2, five, 1f, bounds)
        val down = PdfContinuousGeometry.prefetchCandidates(
            five, 1f, scroll, bounds, cached = emptySet(), extraPages = 2, direction = 1,
        )
        val up = PdfContinuousGeometry.prefetchCandidates(
            five, 1f, scroll, bounds, cached = emptySet(), extraPages = 2, direction = -1,
        )
        assertEquals((0..4).toSet(), down.toSet())
        assertEquals((0..4).toSet(), up.toSet())
        assertTrue(down.indexOf(4) < down.indexOf(1))
        assertTrue(up.indexOf(1) < up.indexOf(4))
        assertTrue(PdfContinuousGeometry.PREFETCH_EXTRA_PAGES >= 3)
    }

    @Test
    fun fillingMeasuredAspectsKeepsTheReadingPageFraction() {
        val estimated = FloatArray(6) { PdfContinuousGeometry.DEFAULT_PAGE_ASPECT }
        val measured = estimated.copyOf().also { it[2] = 1.35f; it[3] = 0.7f }
        val before = PdfContinuousGeometry.layout(estimated, bounds.width)
        val after = PdfContinuousGeometry.layout(measured, bounds.width)
        val lineY = bounds.top + bounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val beforeScroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(3, 0.35f),
            screenY = lineY,
            layout = before,
            zoom = 1f,
            bounds = bounds,
            preservedScrollX = 0f,
        )
        val anchor = PdfContinuousGeometry.verticalAnchorAt(
            lineY, before, 1f, beforeScroll, bounds,
        )!!
        assertEquals(3, anchor.pageIndex)
        val afterScroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = anchor,
            screenY = lineY,
            layout = after,
            zoom = 1f,
            bounds = bounds,
            preservedScrollX = 0f,
        )
        val restored = PdfContinuousGeometry.verticalAnchorAt(
            lineY, after, 1f, afterScroll, bounds,
        )!!
        assertEquals(3, restored.pageIndex)
        assertEquals(anchor.pageFraction, restored.pageFraction, 1e-3f)
    }

    @Test
    fun initialAspectFallbackDoesNotCollapseTheDocument() {
        val estimated = PdfContinuousGeometry.layout(FloatArray(3) {
            PdfContinuousGeometry.DEFAULT_PAGE_ASPECT
        }, bounds.width)
        assertTrue(estimated.totalHeight > 0f)
        assertEquals(3, estimated.pageCount)
        assertEquals(0, PdfContinuousGeometry.currentPage(
            estimated, 1f, Offset.Zero, bounds,
        ))
    }

    @Test
    fun lightFlickGetsEnoughCoastSpeed() {
        assertEquals(0f, PdfContinuousGeometry.flingSpeed(0f), 1e-3f)
        assertEquals(0f, PdfContinuousGeometry.flingSpeed(Float.NaN), 1e-3f)
        assertEquals(PdfContinuousGeometry.MIN_FLING_SPEED, PdfContinuousGeometry.flingSpeed(50f), 1e-3f)
        assertEquals(PdfContinuousGeometry.MIN_FLING_SPEED, PdfContinuousGeometry.flingSpeed(500f), 1e-3f)
        assertEquals(1800f, PdfContinuousGeometry.flingSpeed(1000f), 1e-3f)
        assertEquals(PdfContinuousGeometry.MAX_FLING_SPEED, PdfContinuousGeometry.flingSpeed(50000f), 1e-3f)
        assertTrue(PdfContinuousGeometry.flingSpeed(500f) > 500f)
    }

    @Test
    fun upwardFlingPrefetchesPagesAboveTheViewportFirst() {
        val five = PdfContinuousGeometry.layout(floatArrayOf(1.5f, 1.5f, 1.5f, 1.5f, 1.5f), 1000f)
        val scroll = PdfContinuousGeometry.scrollForPageTop(2, five, 1f, bounds)
        val candidates = PdfContinuousGeometry.prefetchCandidates(
            five, 1f, scroll, bounds, cached = emptySet(), extraPages = 2, direction = -1,
        )
        // The already-visible page (3) must finish before off-screen prefetch (1),
        // otherwise the entering edge stays blank while the worker pre-renders ahead.
        assertTrue(candidates.indexOf(2) < candidates.indexOf(3))
        assertTrue(candidates.indexOf(3) < candidates.indexOf(1))
        assertTrue(candidates.indexOf(1) < candidates.indexOf(4))
        // Entering top edge (page 2) comes before the other visible page (3).
        assertTrue(candidates.indexOf(2) < candidates.indexOf(3))
    }

    @Test
    fun tuningGainFloorAndCeilingApplyToBothReaders() {
        assertEquals(0f, FlingTuning.calculate(0f, 1.8f, 900f, 12000f), 1e-3f)
        assertEquals(900f, FlingTuning.calculate(200f, 1.8f, 900f, 12000f), 1e-3f)
        assertEquals(1800f, FlingTuning.calculate(1000f, 1.8f, 900f, 12000f), 1e-3f)
        assertEquals(12000f, FlingTuning.calculate(20000f, 1.8f, 900f, 12000f), 1e-3f)
        // A ceiling lower than the floor is treated as the floor; speeds remain sane.
        assertEquals(900f, FlingTuning.calculate(1000f, 1f, 900f, 500f), 1e-3f)
        assertTrue(FlingTuning.TEST_PANEL_ENABLED)
    }

}
