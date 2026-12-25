package io.legado.app.feature.reader.nativebody

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderNativePdfGestureMathTest {

    @Test
    fun `single finger pan keeps zoom neutral`() {
        val event = event(
            change(
                id = 0,
                previous = Offset(100f, 100f),
                current = Offset(80f, 70f),
            ),
        )

        val transform = event.calculatePdfPointerTransform()

        assertEquals(1f, transform.zoomChange, 0.0001f)
        assertEquals(Offset(-20f, -30f), transform.panChange)
        assertEquals(Offset(80f, 70f), transform.centroid)
    }

    @Test
    fun `two finger pinch preserves centroid and reports scale`() {
        val event = event(
            change(
                id = 0,
                previous = Offset(100f, 100f),
                current = Offset(50f, 100f),
            ),
            change(
                id = 1,
                previous = Offset(300f, 100f),
                current = Offset(350f, 100f),
            ),
        )

        val transform = event.calculatePdfPointerTransform()

        assertEquals(1.5f, transform.zoomChange, 0.0001f)
        assertEquals(Offset.Zero, transform.panChange)
        assertEquals(Offset(200f, 100f), transform.centroid)
    }

    @Test
    fun `two finger pan keeps zoom neutral`() {
        val event = event(
            change(
                id = 0,
                previous = Offset(100f, 100f),
                current = Offset(110f, 120f),
            ),
            change(
                id = 1,
                previous = Offset(300f, 100f),
                current = Offset(310f, 120f),
            ),
        )

        val transform = event.calculatePdfPointerTransform()

        assertEquals(1f, transform.zoomChange, 0.0001f)
        assertEquals(Offset(10f, 20f), transform.panChange)
        assertEquals(Offset(210f, 120f), transform.centroid)
    }

    @Test
    fun `lifting one pointer does not turn the gesture into a zoom`() {
        val event = event(
            change(
                id = 0,
                previous = Offset(100f, 100f),
                current = Offset(100f, 110f),
            ),
            change(
                id = 1,
                previous = Offset(300f, 100f),
                current = Offset(310f, 100f),
                pressed = false,
            ),
        )

        val transform = event.calculatePdfPointerTransform()

        assertEquals(1f, transform.zoomChange, 0.0001f)
        assertEquals(Offset(0f, 10f), transform.panChange)
        assertEquals(Offset(100f, 110f), transform.centroid)
    }

    @Test
    fun `adding a pointer does not turn the gesture into a zoom`() {
        val event = event(
            change(
                id = 0,
                previous = Offset(100f, 100f),
                current = Offset(100f, 100f),
            ),
            change(
                id = 1,
                previous = Offset(300f, 100f),
                current = Offset(300f, 100f),
                previousPressed = false,
            ),
        )

        val transform = event.calculatePdfPointerTransform()

        assertEquals(1f, transform.zoomChange, 0.0001f)
        assertEquals(Offset.Zero, transform.panChange)
        assertEquals(Offset(200f, 100f), transform.centroid)
    }

    @Test
    fun `cancel contributes no pan or zoom`() {
        val event = event(
            change(
                id = 0,
                previous = Offset(100f, 100f),
                current = Offset(110f, 120f),
                pressed = false,
            ),
            change(
                id = 1,
                previous = Offset(300f, 100f),
                current = Offset(320f, 120f),
                pressed = false,
            ),
        )

        val transform = event.calculatePdfPointerTransform()

        assertEquals(1f, transform.zoomChange, 0.0001f)
        assertEquals(Offset.Zero, transform.panChange)
        assertNull(ReaderNativePdfGestureMath.centroid(event.changes, useCurrent = true))
        assertTrue(transform.centroid == Offset.Zero)
    }

    @Test
    fun `horizontal lock removes x pan but keeps vertical drag`() {
        assertEquals(
            Offset(0f, -40f),
            ReaderNativePdfGestureMath.lockPanToVertical(Offset(20f, -40f)),
        )
    }

    private fun change(
        id: Int,
        previous: Offset,
        current: Offset,
        pressed: Boolean = true,
        previousPressed: Boolean = true,
    ): ReaderRawPointerChange {
        return ReaderRawPointerChange(
            id = id,
            position = current,
            previousPosition = previous,
            pressed = pressed,
            previousPressed = previousPressed,
            uptimeMillis = 0L,
        )
    }

    private fun event(vararg changes: ReaderRawPointerChange): ReaderRawPointerEvent =
        ReaderRawPointerEvent(changes.toList())
}
