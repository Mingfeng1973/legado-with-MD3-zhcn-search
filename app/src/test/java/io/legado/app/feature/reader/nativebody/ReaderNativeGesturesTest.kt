package io.legado.app.feature.reader.nativebody

import android.app.Application
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import io.legado.app.feature.reader.core.transition.ReaderTransitionMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReaderNativeGesturesTest {

    @Test
    fun `tracker exposes pointer deltas and previous pressed state`() {
        val tracker = ReaderRawTouchTracker(
            readerTouchEvent(
                action = MotionEvent.ACTION_DOWN,
                time = 100L,
                points = listOf(0 to Offset(10f, 20f), 1 to Offset(80f, 90f)),
            ),
        )
        assertEquals(Offset(10f, 20f), tracker.down.position)
        assertTrue(tracker.down.pressed)
        assertTrue(tracker.down.previousPressed)

        val moved = tracker.toPointerEvent(
            readerTouchEvent(
                action = MotionEvent.ACTION_MOVE,
                time = 110L,
                points = listOf(0 to Offset(15f, 27f), 1 to Offset(85f, 99f)),
            ),
        )
        val first = moved.changes.first { it.id == 0 }
        assertEquals(Offset(15f, 27f), first.position)
        assertEquals(Offset(10f, 20f), first.previousPosition)
        assertEquals(Offset(5f, 7f), first.positionChange())
        assertTrue(first.pressed)
        assertTrue(first.previousPressed)

        val second = moved.changes.first { it.id == 1 }
        assertEquals(Offset(5f, 9f), second.positionChange())
        assertFalse(second.isConsumed)
        second.consume()
        assertTrue(second.isConsumed)
    }

    @Test
    fun `pointer up lifts only the lifted pointer and final up releases the last`() {
        val tracker = ReaderRawTouchTracker(
            readerTouchEvent(
                action = MotionEvent.ACTION_DOWN,
                time = 100L,
                points = listOf(0 to Offset(10f, 20f), 1 to Offset(80f, 90f)),
            ),
        )

        val pointerUp = tracker.toPointerEvent(
            readerTouchEvent(
                action = MotionEvent.ACTION_POINTER_UP,
                actionIndex = 1,
                time = 120L,
                points = listOf(0 to Offset(12f, 22f), 1 to Offset(82f, 92f)),
            ),
        )
        assertTrue(pointerUp.changes.first { it.id == 0 }.pressed)
        val lifted = pointerUp.changes.first { it.id == 1 }
        assertFalse(lifted.pressed)
        assertTrue(lifted.previousPressed)

        val lastUp = tracker.toPointerEvent(
            readerTouchEvent(
                action = MotionEvent.ACTION_UP,
                time = 130L,
                points = listOf(0 to Offset(12f, 22f)),
            ),
        )
        assertFalse(lastUp.changes.single().pressed)
        assertTrue(lastUp.changes.single().previousPressed)
    }

    @Test
    fun `cancel clears pressed state for every active pointer`() {
        val tracker = ReaderRawTouchTracker(
            readerTouchEvent(
                action = MotionEvent.ACTION_DOWN,
                time = 100L,
                points = listOf(0 to Offset(10f, 20f), 1 to Offset(80f, 90f)),
            ),
        )
        val cancelled = tracker.toPointerEvent(
            readerTouchEvent(
                action = MotionEvent.ACTION_CANCEL,
                time = 140L,
                points = listOf(0 to Offset(11f, 21f), 1 to Offset(81f, 91f)),
            ),
        )
        assertTrue(cancelled.changes.all { !it.pressed && it.previousPressed })
    }

    @Test
    fun `runtime runs down move up in one session then rejects stray events`() = runTest {
        val runtime = ReaderNativeGestureRuntime()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val actions = mutableListOf<Int>()

        val down = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 100L,
            points = listOf(0 to Offset(10f, 20f)),
        )
        assertTrue(
            runtime.onTouchEvent(down, width = 1080, height = 1920, scope = scope) { _, events, _, _ ->
                for (event in events) {
                    actions += event.action
                    if (event.action == MotionEvent.ACTION_UP) break
                }
            },
        )
        down.recycle()

        val move = motionEvent(
            action = MotionEvent.ACTION_MOVE,
            time = 110L,
            points = listOf(0 to Offset(15f, 27f)),
        )
        assertTrue(runtime.onTouchEvent(move, width = 1080, height = 1920, scope = scope) { _, _, _, _ -> })
        move.recycle()

        val up = motionEvent(
            action = MotionEvent.ACTION_UP,
            time = 120L,
            points = listOf(0 to Offset(15f, 27f)),
        )
        assertTrue(runtime.onTouchEvent(up, width = 1080, height = 1920, scope = scope) { _, _, _, _ -> })
        up.recycle()

        advanceUntilIdle()
        assertEquals(listOf(MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), actions)

        val stray = motionEvent(
            action = MotionEvent.ACTION_MOVE,
            time = 130L,
            points = listOf(0 to Offset(20f, 30f)),
        )
        assertFalse(runtime.onTouchEvent(stray, width = 1080, height = 1920, scope = scope) { _, _, _, _ -> })
        stray.recycle()
        runtime.cancel()
    }

    @Test
    fun `runtime cancels an unfinished gesture when a new down arrives`() = runTest {
        val runtime = ReaderNativeGestureRuntime()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        var oldGestureCancelled = false

        val firstDown = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 100L,
            points = listOf(0 to Offset(10f, 20f)),
        )
        runtime.onTouchEvent(firstDown, width = 1080, height = 1920, scope = scope) { _, events, _, _ ->
            try {
                for (event in events) {
                    if (event.action == MotionEvent.ACTION_UP) break
                }
            } finally {
                oldGestureCancelled = true
            }
        }
        firstDown.recycle()
        assertFalse(oldGestureCancelled)

        val secondDown = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 200L,
            points = listOf(0 to Offset(30f, 40f)),
        )
        runtime.onTouchEvent(secondDown, width = 1080, height = 1920, scope = scope) { _, events, _, _ ->
            for (event in events) {
                if (event.action == MotionEvent.ACTION_UP) break
            }
        }
        secondDown.recycle()

        advanceUntilIdle()
        assertTrue(oldGestureCancelled)
        runtime.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `native body view forwards touch samples with its laid-out size`() {
        val view = ReaderNativeBodyView(RuntimeEnvironment.getApplication())
        view.layout(0, 0, 1080, 1920)
        var receivedWidth = -1
        var receivedHeight = -1
        val actions = mutableListOf<Int>()
        view.setGestureHandler { event, width, height ->
            receivedWidth = width
            receivedHeight = height
            actions += event.actionMasked
            true
        }

        val down = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 100L,
            points = listOf(0 to Offset(10f, 20f)),
        )
        assertTrue(view.onTouchEvent(down))
        down.recycle()

        assertEquals(1080, receivedWidth)
        assertEquals(1920, receivedHeight)
        assertEquals(listOf(MotionEvent.ACTION_DOWN), actions)

        view.setGestureHandler(null)
        val ignored = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 200L,
            points = listOf(0 to Offset(10f, 20f)),
        )
        assertFalse(view.onTouchEvent(ignored))
        ignored.recycle()
    }

    @Test
    fun `paged gesture host forwards touches and routing covers every reader mode`() {
        assertTrue(ReaderTransitionMode.entries.all(ReaderNativeGestureRouting::owns))

        val view = ReaderNativeGestureHostView(RuntimeEnvironment.getApplication())
        view.layout(0, 0, 1080, 1920)
        var receivedWidth = -1
        var receivedHeight = -1
        view.setGestureHandler { _, width, height ->
            receivedWidth = width
            receivedHeight = height
            true
        }

        val down = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 100L,
            points = listOf(0 to Offset(10f, 20f)),
        )
        assertTrue(view.onTouchEvent(down))
        down.recycle()
        assertEquals(1080, receivedWidth)
        assertEquals(1920, receivedHeight)

        view.setGestureHandler(null)
        val ignored = motionEvent(
            action = MotionEvent.ACTION_DOWN,
            time = 200L,
            points = listOf(0 to Offset(10f, 20f)),
        )
        assertFalse(view.onTouchEvent(ignored))
        ignored.recycle()
    }

    private fun motionEvent(
        action: Int,
        actionIndex: Int = 0,
        time: Long = 0L,
        points: List<Pair<Int, Offset>>,
    ): MotionEvent {
        val properties = Array(points.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = points[index].first
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(points.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = points[index].second.x
                y = points[index].second.y
                pressure = 1f
                size = 1f
            }
        }
        val fullAction = when (action) {
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP -> action or
                (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

            else -> action
        }
        return MotionEvent.obtain(
            0L,
            time,
            fullAction,
            points.size,
            properties,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }
}

private fun readerTouchEvent(
    action: Int,
    actionIndex: Int = 0,
    time: Long,
    points: List<Pair<Int, Offset>>,
): ReaderTouchEvent = ReaderTouchEvent(
    action = action,
    actionIndex = actionIndex,
    eventTime = time,
    points = points.map { (id, offset) -> ReaderTouchPoint(id, offset.x, offset.y) },
)
