package io.legado.app.feature.reader.nativebody

import androidx.compose.ui.geometry.Offset

/**
 * Pointer geometry for the native PDF gesture loop.
 *
 * The text reader's native loop can keep using Compose's pointer helpers from a
 * different entry point, but PDF pinch/pan needs the same calculations while the
 * event queue contains immutable [ReaderRawPointerChange] samples. Only pointers
 * that were already down are used for zoom and pan so adding or lifting a second
 * finger cannot produce a one-frame zoom jump.
 */
internal data class ReaderNativePdfPointerTransform(
    val zoomChange: Float,
    val panChange: Offset,
    val centroid: Offset,
)

internal object ReaderNativePdfGestureMath {

    fun calculateTransform(changes: List<ReaderRawPointerChange>): ReaderNativePdfPointerTransform {
        val centroid = centroid(changes, useCurrent = true) ?: Offset.Zero
        return ReaderNativePdfPointerTransform(
            zoomChange = calculateZoom(changes),
            panChange = calculatePan(changes),
            centroid = centroid,
        )
    }

    fun centroid(changes: List<ReaderRawPointerChange>, useCurrent: Boolean): Offset? {
        var sum = Offset.Zero
        var count = 0
        for (change in changes) {
            val pressed = if (useCurrent) change.pressed else change.previousPressed
            if (!pressed) continue
            sum += if (useCurrent) change.position else change.previousPosition
            count++
        }
        return if (count == 0) null else sum / count.toFloat()
    }

    /**
     * Only a pair that stayed down for the whole event participates. This keeps
     * centroid movement while one finger is lifted from being mistaken for a
     * pinch. A single finger therefore always returns 1 for zoom.
     */
    fun calculateZoom(changes: List<ReaderRawPointerChange>): Float {
        val common = changes.filter { it.pressed && it.previousPressed }
        if (common.size < 2) return 1f
        val currentCentroid = centroid(common, useCurrent = true) ?: return 1f
        val previousCentroid = centroid(common, useCurrent = false) ?: return 1f
        var weightedZoom = 0f
        var weight = 0f
        for (change in common) {
            val currentDistance = (change.position - currentCentroid).getDistance()
            val previousDistance = (change.previousPosition - previousCentroid).getDistance()
            if (currentDistance <= 0f || previousDistance <= 0f) continue
            weightedZoom += (currentDistance / previousDistance) * currentDistance
            weight += currentDistance
        }
        return if (weight > 0f) weightedZoom / weight else 1f
    }

    fun calculatePan(changes: List<ReaderRawPointerChange>): Offset {
        var pan = Offset.Zero
        var count = 0
        for (change in changes) {
            if (change.pressed && change.previousPressed) {
                pan += change.position - change.previousPosition
                count++
            }
        }
        return if (count == 0) Offset.Zero else pan / count.toFloat()
    }

    fun lockPanToVertical(pan: Offset): Offset = Offset(0f, pan.y)
}

internal fun ReaderRawPointerEvent.calculatePdfPointerTransform(): ReaderNativePdfPointerTransform =
    ReaderNativePdfGestureMath.calculateTransform(changes)
