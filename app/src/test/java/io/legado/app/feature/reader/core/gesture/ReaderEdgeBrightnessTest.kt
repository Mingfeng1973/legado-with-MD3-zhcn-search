package io.legado.app.feature.reader.core.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderEdgeBrightnessTest {
    @Test
    fun edgesAreNarrowAndSymmetric() {
        assertTrue(ReaderEdgeBrightness.isOnEdge(10f, 1000f, 60f))
        assertFalse(ReaderEdgeBrightness.isOnEdge(500f, 1000f, 60f))
        assertTrue(ReaderEdgeBrightness.isOnEdge(970f, 1000f, 60f))
        assertTrue(ReaderEdgeBrightness.isOnEdge(940f, 1000f, 60f))
        assertFalse(ReaderEdgeBrightness.isOnEdge(939f, 1000f, 60f))
    }

    @Test
    fun verticalSwipeMustDominateAndPassSlop() {
        assertTrue(ReaderEdgeBrightness.isVerticalSwipe(2f, 100f, 24f))
        assertFalse(ReaderEdgeBrightness.isVerticalSwipe(100f, 100f, 24f))
        assertFalse(ReaderEdgeBrightness.isVerticalSwipe(0f, 10f, 24f))
    }

    @Test
    fun upwardSwipeBrightensAndClamps() {
        assertEquals(60, ReaderEdgeBrightness.valueForDrag(40, 500f, 300f, 1000f))
        assertEquals(100, ReaderEdgeBrightness.valueForDrag(90, 500f, 0f, 1000f))
        assertEquals(1, ReaderEdgeBrightness.valueForDrag(10, 0f, 500f, 1000f))
    }

    @Test
    fun downwardSwipeDims() {
        assertEquals(40, ReaderEdgeBrightness.valueForDrag(60, 100f, 300f, 1000f))
    }
}
