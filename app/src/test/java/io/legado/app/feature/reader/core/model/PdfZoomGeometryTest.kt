package io.legado.app.feature.reader.core.model

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfZoomGeometryTest {

    private val bounds = Rect(0f, 100f, 1000f, 2100f)
    private val fit = PdfZoomGeometry.fitRect(600f, 800f, bounds)

    @Test
    fun fitRectIsCenteredInsideBoundsWithoutStretching() {
        val fit = PdfZoomGeometry.fitRect(800f, 1200f, bounds)
        assertEquals(1000f, fit.width, 1e-3f)
        assertEquals(1500f, fit.height, 1e-3f)
        assertEquals(1100f, fit.center.y, 1e-3f)
        assertEquals(500f, fit.center.x, 1e-3f)
        assertTrue(fit.top >= bounds.top && fit.bottom <= bounds.bottom)
        assertTrue(fit.left >= bounds.left && fit.right <= bounds.right)
    }

    @Test
    fun zoomAtMinimumNeverLeavesBounds() {
        assertEquals(Offset.Zero, PdfZoomGeometry.clampPan(fit, bounds, 1f, Offset(500f, 500f)))
        val zoomed = PdfZoomGeometry.transformRect(fit, 2f, Offset.Zero)
        assertTrue(zoomed.width == fit.width * 2f)
        assertTrue(zoomed.height == fit.height * 2f)
    }

    @Test
    fun clampPanKeepsZoomedPageCoveringBounds() {
        val zoom = 4f
        val width = fit.width * zoom
        val height = fit.height * zoom
        val clamped = PdfZoomGeometry.clampPan(fit, bounds, zoom, Offset(10_000f, -10_000f))
        val rect = PdfZoomGeometry.transformRect(fit, zoom, clamped)
        assertTrue(rect.left <= bounds.left + 1e-3f)
        assertTrue(rect.right >= bounds.right - 1e-3f)
        assertTrue(rect.top <= bounds.top + 1e-3f)
        assertTrue(rect.bottom >= bounds.bottom - 1e-3f)
        assertTrue(width > bounds.width || height > bounds.height)
    }

    @Test
    fun pinchKeepsFocalPageContentUnderTheCentroid() {
        val oldZoom = 2f
        val oldPan = Offset.Zero
        val oldRect = PdfZoomGeometry.transformRect(fit, oldZoom, oldPan)
        val centroid = Offset(600f, 1000f)
        val fraction = Offset(
            (centroid.x - oldRect.left) / oldRect.width,
            (centroid.y - oldRect.top) / oldRect.height,
        )
        val (newZoom, newPan) = PdfZoomGeometry.zoomAround(
            fit = fit,
            bounds = bounds,
            zoom = oldZoom,
            pan = oldPan,
            zoomChange = 2f,
            panChange = Offset.Zero,
            centroid = centroid,
        )
        val newRect = PdfZoomGeometry.transformRect(fit, newZoom, newPan)
        assertEquals(oldFractionOnScreen(newRect, fraction).x, centroid.x, 1f)
        assertEquals(oldFractionOnScreen(newRect, fraction).y, centroid.y, 1f)
    }

    @Test
    fun zoomIsClampedAndNeverExceedsMaximum() {
        val (zoom, _) = PdfZoomGeometry.zoomAround(
            fit, bounds, 3.5f, Offset.Zero, 2f, Offset.Zero, Offset(400f, 400f),
        )
        assertEquals(PdfZoomGeometry.MAX_ZOOM, zoom, 1e-4f)
        val (minZoom, pan) = PdfZoomGeometry.zoomAround(
            fit, bounds, 2f, Offset(100f, 100f), 0.01f, Offset.Zero, Offset(400f, 400f),
        )
        assertEquals(PdfZoomGeometry.MIN_ZOOM, minZoom, 1e-4f)
        assertEquals(Offset.Zero, pan)
    }

    @Test
    fun renderRegionIncludesOverscanButStaysOnPage() {
        val display = PdfZoomGeometry.transformRect(fit, 4f, Offset.Zero)
        val visible = PdfZoomGeometry.visiblePageScreenRect(display, bounds)!!
        val region = PdfZoomGeometry.renderPageFraction(display, bounds)!!
        assertTrue(region.left <= ((visible.left - display.left) / display.width).coerceIn(0f, 1f) + 1e-4f)
        assertTrue(region.right >= ((visible.right - display.left) / display.width).coerceIn(0f, 1f) - 1e-4f)
        assertTrue(region.left >= 0f && region.top >= 0f && region.right <= 1f && region.bottom <= 1f)
        assertFalse(region.width >= 1f && region.height >= 1f)
    }

    @Test
    fun fullyOutsidePageHasNoVisibleFraction() {
        val display = Rect(0f, 0f, 100f, 100f)
        assertNull(PdfZoomGeometry.visiblePageFraction(display, Rect(200f, 200f, 400f, 400f)))
    }

    @Test
    fun contentBoundsFallBackToViewportWhenInsetsTakeAllSpace() {
        val fallback = PdfZoomGeometry.contentBounds(Size(1080f, 1920f), 600, 0, 600, 0)
        assertEquals(Rect(0f, 0f, 1080f, 1920f), fallback)
        val safe = PdfZoomGeometry.contentBounds(Size(1080f, 1920f), 10, 30, 20, 40)
        assertEquals(Rect(10f, 30f, 1060f, 1880f), safe)
    }

    @Test
    fun panMovesWithinTheAllowedEdgesAtHighZoom() {
        val zoom = 4f
        val right = PdfZoomGeometry.clampPan(fit, bounds, zoom, Offset(10_000f, 0f))
        val left = PdfZoomGeometry.clampPan(fit, bounds, zoom, Offset(-10_000f, 0f))
        assertTrue(right.x > 0f)
        assertTrue(left.x < 0f)
        // The page must stop exactly at the edge rather than continuing into empty space.
        val rightRect = PdfZoomGeometry.transformRect(fit, zoom, right)
        assertEquals(bounds.left, rightRect.left, 1e-3f)
        val leftRect = PdfZoomGeometry.transformRect(fit, zoom, left)
        assertEquals(bounds.right, leftRect.right, 1e-3f)
        // Vertical movement is also allowed only when the page overflows that axis.
        val vertical = PdfZoomGeometry.clampPan(fit, bounds, zoom, Offset(0f, -10_000f))
        val verticalRect = PdfZoomGeometry.transformRect(fit, zoom, vertical)
        assertEquals(bounds.bottom, verticalRect.bottom, 1e-3f)
    }

    private fun oldFractionOnScreen(rect: Rect, fraction: Offset): Offset =
        Offset(rect.left + rect.width * fraction.x, rect.top + rect.height * fraction.y)
}
