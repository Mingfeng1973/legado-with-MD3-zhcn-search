package io.legado.app.feature.reader.core.gesture

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure geometry for the optional screen-edge brightness gesture. Reading brightness is
 * represented on a 1..100 scale; a vertical swipe over most of the screen height sweeps
 * the full range. Left and right edges behave identically.
 */
object ReaderEdgeBrightness {
    /** Width of each edge hit strip, in dp. Kept narrow so it does not fight page drags. */
    const val EDGE_WIDTH_DP = 20f

    const val MIN_BRIGHTNESS = 1
    const val MAX_BRIGHTNESS = 100

    fun isOnEdge(x: Float, viewportWidth: Float, edgeWidthPx: Float): Boolean {
        if (viewportWidth <= 0f || edgeWidthPx <= 0f) return false
        return x <= edgeWidthPx || x >= viewportWidth - edgeWidthPx
    }

    /** A vertical swipe must dominate the horizontal axis so page turns/panning stay intact. */
    fun isVerticalSwipe(totalX: Float, totalY: Float, slopPx: Float): Boolean {
        val ax = abs(totalX)
        val ay = abs(totalY)
        return ay >= slopPx && ay > ax
    }

    /** Upward movement brightens, downward movement dims. */
    fun valueForDrag(
        startBrightness: Int,
        startY: Float,
        currentY: Float,
        viewportHeight: Float,
    ): Int {
        if (viewportHeight <= 0f) return startBrightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        val delta = (startY - currentY) / viewportHeight * MAX_BRIGHTNESS
        return (startBrightness + delta).roundToInt().coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
    }
}
