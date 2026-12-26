package io.legado.app.feature.reader.nativebody

import android.view.MotionEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.util.VelocityTracker
import io.legado.app.feature.reader.core.gesture.ReaderEdgeBrightness
import io.legado.app.feature.reader.core.gesture.ReaderTapAction
import io.legado.app.feature.reader.core.gesture.ReaderTapActionGrid
import io.legado.app.feature.reader.core.model.FlingTuning
import io.legado.app.feature.reader.core.model.PdfContinuousGeometry
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val PDF_LONG_PRESS_TIMEOUT_MS = 600L
private const val PDF_TAP_SLOP_PX = 12f
private const val PDF_DOUBLE_TAP_INTERVAL_MS = 320L

/**
 * The PDF host seam. The controller owns gesture state and coordinate math but
 * never owns the document, page index, renderer or reader progress. Those stay
 * with the Compose host and controller callbacks below.
 */
internal interface ReaderNativePdfGestureHost {
    val scope: CoroutineScope

    fun currentLayout(): PdfContinuousGeometry.Layout
    fun currentBounds(): Rect
    fun currentZoom(): Float
    fun currentScroll(): Offset
    fun applyViewport(zoom: Float, scroll: Offset)
    fun isHorizontalPanLocked(): Boolean

    fun currentMotionJob(): Job?
    fun updateMotionJob(job: Job?)
    fun decay(): DecayAnimationSpec<Float>

    fun isEdgeBrightnessEnabled(): Boolean
    fun edgeBrightnessWidthPx(): Float
    fun edgeBrightnessSlopPx(): Float
    fun startEdgeBrightness(): Int
    fun previewBrightness(value: Int)
    fun commitBrightness(value: Int)
    fun cancelBrightness(value: Int)
    fun setEdgeBrightnessHud(value: Int?)
    fun setScrollingDirection(direction: Int)

    fun tapActionGrid(): ReaderTapActionGrid
    fun onOtherTapAction(action: ReaderTapAction)
    fun onLongPress(pageIndex: Int, offset: Offset)
    fun onInteraction()
    fun onPageBoundary(direction: ReaderTurnDirection)
    fun onSettled()
    fun setUserInteracting(active: Boolean)
    fun onGestureStarted()
    fun isLockButtonHit(x: Float, y: Float, width: Int, height: Int): Boolean
}

/**
 * PDF continuous-scroll gesture arbiter. It receives raw [ReaderTouchEvent]s from
 * [ReaderNativeGestureRuntime] and applies the same pixel/geometry policies as the
 * previous Compose pointer loop without retaining Compose pointer objects.
 */
internal class ReaderNativePdfGestureController(
    private val host: ReaderNativePdfGestureHost,
) {
    private data class PendingTap(
        val position: Offset,
        val width: Int,
        val height: Int,
    )

    private var lastTapAt = 0L
    private var pendingTap: PendingTap? = null
    private var pendingTapJob: Job? = null
    private var closed = false
    private var activeGestureSerial = 0L

    fun close() {
        closed = true
        host.currentMotionJob()?.cancel()
        pendingTapJob?.cancel()
        pendingTapJob = null
        pendingTap = null
    }

    fun currentPageOrNull(): Int? =
        PdfContinuousGeometry.currentPage(
            host.currentLayout(),
            host.currentZoom(),
            host.currentScroll(),
            host.currentBounds(),
        )

    fun currentPage(): Int = currentPageOrNull() ?: 0

    fun smoothScrollToPage(targetPage: Int) {
        val layout = host.currentLayout()
        if (layout.pageCount <= 0) return
        val bounds = host.currentBounds()
        if (bounds.width <= 0f || bounds.height <= 0f) return
        val from = host.currentScroll()
        val zoom = host.currentZoom()
        val target = targetPage.coerceIn(0, layout.pageCount - 1)
        val to = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(target, 0f),
            screenY = bounds.top,
            layout = layout,
            zoom = zoom,
            bounds = bounds,
            preservedScrollX = from.x,
        )
        if (to == from) return
        host.currentMotionJob()?.cancel()
        val job = host.scope.launch {
            try {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 280,
                        easing = FastOutSlowInEasing,
                    ),
                ) { fraction, _ ->
                    host.applyViewport(
                        zoom,
                        Offset(
                            from.x + (to.x - from.x) * fraction,
                            from.y + (to.y - from.y) * fraction,
                        ),
                    )
                }
            } finally {
                host.onSettled()
            }
        }
        host.updateMotionJob(job)
    }

    fun turnPage(direction: ReaderTurnDirection) {
        val current = currentPage()
        val target = if (direction == ReaderTurnDirection.NEXT) current + 1 else current - 1
        if (target !in 0 until host.currentLayout().pageCount) {
            host.onPageBoundary(direction)
            return
        }
        smoothScrollToPage(target)
    }

    /** 以双击点为锚点平滑缩放到目标倍数，而不是直接跳变 viewport。 */
    fun smoothZoomTo(targetZoom: Float, anchorScreen: Offset) {
        val layout = host.currentLayout()
        val bounds = host.currentBounds()
        if (bounds.width <= 0f || bounds.height <= 0f) return
        val fromZoom = host.currentZoom()
        val fromScroll = host.currentScroll()
        if (abs(fromZoom - targetZoom) <= 0.001f) {
            host.onSettled()
            return
        }
        val horizontalLocked = host.isHorizontalPanLocked()
        host.currentMotionJob()?.cancel()
        val job = host.scope.launch {
            try {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 320,
                        easing = FastOutSlowInEasing,
                    ),
                ) { fraction, _ ->
                    val zoom = fromZoom + (targetZoom - fromZoom) * fraction
                    val changed = PdfContinuousGeometry.zoomTo(
                        layout = layout,
                        bounds = bounds,
                        zoom = fromZoom,
                        scroll = fromScroll,
                        targetZoom = zoom,
                        anchorScreen = anchorScreen,
                    )
                    val newScroll = if (horizontalLocked) {
                        PdfContinuousGeometry.clampScroll(
                            changed.second.copy(x = fromScroll.x),
                            layout,
                            zoom,
                            bounds,
                        )
                    } else {
                        changed.second
                    }
                    host.applyViewport(zoom, newScroll)
                }
            } finally {
                host.onSettled()
            }
        }
        host.updateMotionJob(job)
    }

    private fun cancelPendingTap() {
        pendingTapJob?.cancel()
        pendingTapJob = null
        pendingTap = null
    }

    private fun dispatchTap(tap: PendingTap) {
        val action = host.tapActionGrid().actionAt(
            tap.position.x,
            tap.position.y,
            tap.width.toFloat(),
            tap.height.toFloat(),
        )
        when (action) {
            ReaderTapAction.NEXT_PAGE -> turnPage(ReaderTurnDirection.NEXT)
            ReaderTapAction.PREVIOUS_PAGE -> turnPage(ReaderTurnDirection.PREVIOUS)
            else -> host.onOtherTapAction(action)
        }
    }

    private fun scheduleTap(tap: PendingTap) {
        pendingTapJob?.cancel()
        pendingTap = tap
        pendingTapJob = host.scope.launch {
            delay(PDF_DOUBLE_TAP_INTERVAL_MS)
            if (!closed && pendingTap === tap) {
                pendingTap = null
                dispatchTap(tap)
            }
        }
    }

    private fun startFling(unit: Offset, speed: Float) {
        if (speed <= 0f) return
        if (host.isHorizontalPanLocked() && unit.y == 0f) return
        host.currentMotionJob()?.cancel()
        val job = host.scope.launch {
            try {
                var lastValue = 0f
                Animatable(0f).animateDecay(speed, host.decay()) {
                    val travelled = value - lastValue
                    lastValue = value
                    if (unit.y != 0f) {
                        host.setScrollingDirection(if (unit.y < 0f) 1 else -1)
                    }
                    val locked = host.isHorizontalPanLocked()
                    val moved = if (locked) {
                        Offset(0f, unit.y * travelled)
                    } else {
                        unit * travelled
                    }
                    val next = PdfContinuousGeometry.clampScroll(
                        host.currentScroll() - moved,
                        host.currentLayout(),
                        host.currentZoom(),
                        host.currentBounds(),
                    )
                    host.applyViewport(host.currentZoom(), next)
                }
            } finally {
                host.onSettled()
            }
        }
        host.updateMotionJob(job)
    }

    suspend fun runGesture(
        downEvent: ReaderTouchEvent,
        events: Channel<ReaderTouchEvent>,
        width: Int,
        height: Int,
    ) {
        if (closed) return
        val tracker = ReaderRawTouchTracker(downEvent)
        val down = tracker.down
        val widthPx = host.edgeBrightnessWidthPx()
        val edgeSlopPx = host.edgeBrightnessSlopPx()

        if (host.isLockButtonHit(down.position.x, down.position.y, width, height)) {
            host.onInteraction()
            while (true) {
                val touch = events.receive()
                if (touch.action == MotionEvent.ACTION_CANCEL) break
                val event = tracker.toPointerEvent(touch)
                if (event.changes.none { it.pressed }) break
            }
            return
        }

        host.currentMotionJob()?.cancel()
        val gestureSerial = ++activeGestureSerial
        host.setUserInteracting(true)
        host.onGestureStarted()
        host.onInteraction()
        cancelPendingTap()
        val nowAtDown = System.currentTimeMillis()
        val doubleTapCandidate = nowAtDown - lastTapAt <= PDF_DOUBLE_TAP_INTERVAL_MS
        if (doubleTapCandidate) lastTapAt = 0L

        val velocityTracker = VelocityTracker().also {
            it.addPosition(down.uptimeMillis, down.position)
        }
        var totalDrag = 0f
        var dragOffset = Offset.Zero
        var moved = false
        var multiTouch = false
        var longPressed = false
        var active = true
        var released = false
        var edgeBrightnessActive = false
        var edgeBrightnessCancelled = false
        var edgeBrightnessSettled = false
        var edgeBrightnessStartValue = 0
        var edgeBrightnessValue = 0
        val edgeBrightnessCandidate = host.isEdgeBrightnessEnabled() &&
            ReaderEdgeBrightness.isOnEdge(
                down.position.x,
                width.toFloat(),
                widthPx,
            )
        var edgeBrightnessPending = edgeBrightnessCandidate

        val longPressJob = host.scope.launch {
            delay(PDF_LONG_PRESS_TIMEOUT_MS)
            if (!closed && gestureSerial == activeGestureSerial && !moved && !longPressed) {
                longPressed = true
                val target = PdfContinuousGeometry.pageAtScreenPoint(
                    down.position,
                    host.currentLayout(),
                    host.currentZoom(),
                    host.currentScroll(),
                    host.currentBounds(),
                )
                if (target != null) host.onLongPress(target, down.position)
            }
        }

        try {
            while (active) {
                val touch = events.receive()
                if (touch.action == MotionEvent.ACTION_CANCEL) break
                val event = tracker.toPointerEvent(touch)
                val primary = event.changes.firstOrNull { it.id == down.id && it.pressed }
                    ?: event.changes.firstOrNull { it.pressed }
                    ?: event.changes.firstOrNull { it.id == down.id }
                    ?: event.changes.firstOrNull()
                    ?: break
                val allUp = event.changes.none { it.pressed }
                val transform = event.calculatePdfPointerTransform()

                if (edgeBrightnessActive && event.changes.size > 1) {
                    edgeBrightnessActive = false
                    edgeBrightnessCancelled = true
                    host.cancelBrightness(edgeBrightnessStartValue)
                    host.setEdgeBrightnessHud(null)
                }
                if (edgeBrightnessCancelled) {
                    if (allUp) {
                        released = true
                        active = false
                    }
                    continue
                }
                if (longPressed) {
                    if (allUp) {
                        released = true
                        active = false
                    }
                    continue
                }
                if (event.changes.size > 1) {
                    multiTouch = true
                    longPressJob.cancel()
                }
                val delta = primary.positionChange()
                dragOffset += delta

                if (edgeBrightnessPending && !edgeBrightnessActive &&
                    !longPressed && !multiTouch && event.changes.size == 1 &&
                    ReaderEdgeBrightness.isVerticalSwipe(
                        dragOffset.x,
                        dragOffset.y,
                        edgeSlopPx,
                    )
                ) {
                    edgeBrightnessActive = true
                    edgeBrightnessPending = false
                    edgeBrightnessStartValue = host.startEdgeBrightness()
                        .coerceIn(
                            ReaderEdgeBrightness.MIN_BRIGHTNESS,
                            ReaderEdgeBrightness.MAX_BRIGHTNESS,
                        )
                    edgeBrightnessValue = edgeBrightnessStartValue
                    longPressJob.cancel()
                    moved = true
                    host.currentMotionJob()?.cancel()
                    host.previewBrightness(edgeBrightnessValue)
                    host.setEdgeBrightnessHud(edgeBrightnessValue)
                    primary.consume()
                    continue
                }

                if (edgeBrightnessPending && !edgeBrightnessActive &&
                    !longPressed && !multiTouch && event.changes.size == 1
                ) {
                    if (allUp) {
                        // A plain edge tap still belongs to the configured tap zones.
                        edgeBrightnessPending = false
                    } else if (abs(dragOffset.x) > abs(dragOffset.y) &&
                        abs(dragOffset.x) >= edgeSlopPx
                    ) {
                        // Clearly horizontal: release the pending edge swipe into normal PDF panning.
                        edgeBrightnessPending = false
                        moved = true
                        longPressJob.cancel()
                        val layout = host.currentLayout()
                        val bounds = host.currentBounds()
                        val zoom = host.currentZoom()
                        val pan = if (host.isHorizontalPanLocked()) {
                            ReaderNativePdfGestureMath.lockPanToVertical(dragOffset)
                        } else {
                            dragOffset
                        }
                        host.applyViewport(
                            zoom,
                            PdfContinuousGeometry.clampScroll(
                                host.currentScroll() - pan,
                                layout,
                                zoom,
                                bounds,
                            ),
                        )
                        primary.consume()
                        continue
                    } else {
                        primary.consume()
                        continue
                    }
                }

                if (edgeBrightnessActive) {
                    edgeBrightnessValue = ReaderEdgeBrightness.valueForDrag(
                        edgeBrightnessStartValue,
                        down.position.y,
                        primary.position.y,
                        height.toFloat(),
                    )
                    host.previewBrightness(edgeBrightnessValue)
                    host.setEdgeBrightnessHud(edgeBrightnessValue)
                    primary.consume()
                    if (allUp) {
                        released = true
                        active = false
                    }
                    continue
                }

                if (event.changes.size > 1 || transform.zoomChange != 1f) {
                    if (transform.zoomChange != 1f) multiTouch = true
                    if (transform.zoomChange != 1f || transform.panChange != Offset.Zero) {
                        moved = true
                        longPressJob.cancel()
                        val layout = host.currentLayout()
                        val bounds = host.currentBounds()
                        val zoom = host.currentZoom()
                        val scroll = host.currentScroll()
                        val changed = PdfContinuousGeometry.transformGesture(
                            layout = layout,
                            bounds = bounds,
                            zoom = zoom,
                            scroll = scroll,
                            zoomChange = transform.zoomChange,
                            panChange = transform.panChange,
                            centroid = transform.centroid,
                        )
                        val newScroll = if (host.isHorizontalPanLocked()) {
                            PdfContinuousGeometry.clampScroll(
                                changed.second.copy(x = scroll.x),
                                layout,
                                changed.first,
                                bounds,
                            )
                        } else {
                            changed.second
                        }
                        host.applyViewport(changed.first, newScroll)
                    }
                } else {
                    totalDrag += delta.getDistance()
                    if (totalDrag > PDF_TAP_SLOP_PX) {
                        moved = true
                        longPressJob.cancel()
                        if (delta.y != 0f) {
                            host.setScrollingDirection(if (delta.y < 0f) 1 else -1)
                        }
                        val layout = host.currentLayout()
                        val bounds = host.currentBounds()
                        val zoom = host.currentZoom()
                        val pan = if (host.isHorizontalPanLocked()) {
                            ReaderNativePdfGestureMath.lockPanToVertical(delta)
                        } else {
                            delta
                        }
                        host.applyViewport(
                            zoom,
                            PdfContinuousGeometry.clampScroll(
                                host.currentScroll() - pan,
                                layout,
                                zoom,
                                bounds,
                            ),
                        )
                    }
                    velocityTracker.addPosition(primary.uptimeMillis, primary.position)
                }

                if (allUp) {
                    released = true
                    active = false
                }
            }

            host.setUserInteracting(false)
            if (edgeBrightnessActive) {
                if (released && !edgeBrightnessCancelled) {
                    host.commitBrightness(edgeBrightnessValue)
                } else if (!edgeBrightnessCancelled) {
                    host.cancelBrightness(edgeBrightnessStartValue)
                }
                host.setEdgeBrightnessHud(edgeBrightnessValue)
                edgeBrightnessSettled = true
                return
            }
            if (edgeBrightnessCancelled) {
                host.setEdgeBrightnessHud(null)
                edgeBrightnessSettled = true
                return
            }
            if (!released) return
            host.onInteraction()
            if (longPressed) {
                lastTapAt = 0L
                return
            }

            if (!moved && !multiTouch && totalDrag <= PDF_TAP_SLOP_PX) {
                if (doubleTapCandidate) {
                    lastTapAt = 0L
                    val zoom = host.currentZoom()
                    val targetZoom = if (zoom > 1.05f) {
                        1f
                    } else {
                        PdfContinuousGeometry.DOUBLE_TAP_ZOOM
                    }
                    smoothZoomTo(targetZoom, down.position)
                } else {
                    lastTapAt = System.currentTimeMillis()
                    scheduleTap(PendingTap(down.position, width, height))
                    host.onSettled()
                }
                return
            }

            lastTapAt = 0L
            if (moved && !multiTouch) {
                val vector = velocityTracker.calculateVelocity().let {
                    Offset(it.x, it.y)
                }
                val rawSpeed = vector.getDistance()
                val speed = FlingTuning.tunedSpeed(rawSpeed)
                val unit = if (rawSpeed > 0f) vector / rawSpeed else Offset.Zero
                if (speed > 0f && (!host.isHorizontalPanLocked() || unit.y != 0f)) {
                    startFling(unit, speed)
                }
            }
            host.onSettled()
        } finally {
            longPressJob.cancel()
            if (edgeBrightnessActive && !edgeBrightnessSettled) {
                host.cancelBrightness(edgeBrightnessStartValue)
                host.setEdgeBrightnessHud(null)
            }
            if (gestureSerial == activeGestureSerial) {
                host.setUserInteracting(false)
            }
        }
    }
}
