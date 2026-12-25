package io.legado.app.feature.reader.nativebody

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import io.legado.app.feature.reader.core.transition.ReaderTransitionMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Immutable touch sample handed from the native body View to the reader gesture coroutine.
 * Keeping this detached from MotionEvent avoids retaining/recycling framework events while the
 * gesture loop is suspended between frames.
 */
internal class ReaderTouchPoint(
    val id: Int,
    val x: Float,
    val y: Float,
)

internal class ReaderTouchEvent(
    val action: Int,
    val actionIndex: Int,
    val eventTime: Long,
    val points: List<ReaderTouchPoint>,
)

internal fun MotionEvent.toReaderTouchEvent(): ReaderTouchEvent {
    val points = ArrayList<ReaderTouchPoint>(pointerCount)
    for (index in 0 until pointerCount) {
        points += ReaderTouchPoint(
            id = getPointerId(index),
            x = getX(index),
            y = getY(index),
        )
    }
    return ReaderTouchEvent(
        action = actionMasked,
        actionIndex = actionIndex,
        eventTime = eventTime,
        points = points,
    )
}

/**
 * Minimal pointer-change facade for the old scroll-mode gesture loop. It intentionally matches
 * only the pointer APIs that loop used, so the feature logic can be migrated without changing
 * its semantics.
 */
internal class ReaderRawPointerChange(
    val id: Int,
    val position: Offset,
    val previousPosition: Offset,
    val pressed: Boolean,
    val previousPressed: Boolean,
    val uptimeMillis: Long,
) {
    private var consumed = false

    fun positionChange(): Offset = position - previousPosition

    fun consume() {
        consumed = true
    }

    val isConsumed: Boolean
        get() = consumed
}

internal class ReaderRawPointerEvent(
    val changes: List<ReaderRawPointerChange>,
)

/**
 * Tracks previous positions/pressed state so the migrated loop can keep using
 * positionChange()/previousPressed exactly like Compose's PointerInputChange.
 */
internal class ReaderRawTouchTracker(private val downEvent: ReaderTouchEvent) {
    val down: ReaderRawPointerChange
    private val downPointerId: Int
    private val lastPositions = HashMap<Int, Offset>()
    private val lastPressed = HashMap<Int, Boolean>()

    init {
        val pointer = downEvent.points.first()
        downPointerId = pointer.id
        val position = Offset(pointer.x, pointer.y)
        down = ReaderRawPointerChange(
            id = pointer.id,
            position = position,
            previousPosition = position,
            pressed = true,
            previousPressed = true,
            uptimeMillis = downEvent.eventTime,
        )
        downEvent.points.forEach { point ->
            lastPositions[point.id] = Offset(point.x, point.y)
            lastPressed[point.id] = true
        }
    }

    fun toPointerEvent(event: ReaderTouchEvent): ReaderRawPointerEvent {
        val action = event.action
        val liftedPointerId = when (action) {
            MotionEvent.ACTION_UP -> downPointerId
            MotionEvent.ACTION_POINTER_UP -> event.points.getOrNull(event.actionIndex)?.id
            else -> null
        }
        val changes = event.points.map { point ->
            val position = Offset(point.x, point.y)
            val previousPosition = lastPositions[point.id] ?: position
            val previousPressed = lastPressed[point.id] ?: false
            val pressed = when (action) {
                MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_UP -> false

                MotionEvent.ACTION_POINTER_UP -> point.id != liftedPointerId
                else -> true
            }
            ReaderRawPointerChange(
                id = point.id,
                position = position,
                previousPosition = previousPosition,
                pressed = pressed,
                previousPressed = previousPressed,
                uptimeMillis = event.eventTime,
            )
        }
        event.points.forEach { point ->
            lastPositions[point.id] = Offset(point.x, point.y)
            lastPressed[point.id] = when (action) {
                MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_UP -> false

                MotionEvent.ACTION_POINTER_UP -> point.id != liftedPointerId
                else -> true
            }
        }
        return ReaderRawPointerEvent(changes)
    }
}

/**
 * Feeds native body touches into one coroutine per gesture.
 *
 * DOWN starts a fresh session. All later events of that gesture are appended to a channel and
 * consumed by the migrated coroutine on the main thread. A new DOWN cancels an unfinished
 * session; a held channel is never shared across gestures.
 */
internal class ReaderNativeGestureRuntime {
    private var activeChannel: Channel<ReaderTouchEvent>? = null
    private var activeJob: Job? = null

    fun onTouchEvent(
        event: MotionEvent,
        width: Int,
        height: Int,
        scope: CoroutineScope,
        runGesture: suspend (
            down: ReaderTouchEvent,
            events: Channel<ReaderTouchEvent>,
            width: Int,
            height: Int,
        ) -> Unit,
    ): Boolean {
        val touch = event.toReaderTouchEvent()
        if (touch.action == MotionEvent.ACTION_DOWN) {
            activeJob?.cancel()
            activeChannel?.close()
            val channel = Channel<ReaderTouchEvent>(Channel.UNLIMITED)
            activeChannel = channel
            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    runGesture(touch, channel, width, height)
                } finally {
                    if (activeChannel === channel) {
                        activeChannel = null
                        activeJob = null
                    }
                }
            }
            activeJob = job
            return true
        }
        val channel = activeChannel ?: return false
        channel.trySend(touch)
        return true
    }

    /** Ends a gesture when the host leaves composition or switches away from the native path. */
    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        activeChannel?.close()
        activeChannel = null
    }
}

internal fun interface ReaderNativeBodyGestureHandler {
    fun onTouchEvent(event: MotionEvent, width: Int, height: Int): Boolean
}

/**
 * Single routing source for native versus Compose touch ownership.
 *
 * SCROLL always uses the native body. Paged/curl modes use the transparent native gesture
 * host in v125; keep this switch available for an emergency fallback while paged/curl
 * regression verification is still in progress.
 */
internal object ReaderNativeGestureRouting {
    private const val PAGED_ENABLED = true

    fun owns(mode: ReaderTransitionMode): Boolean =
        mode == ReaderTransitionMode.SCROLL || PAGED_ENABLED
}
