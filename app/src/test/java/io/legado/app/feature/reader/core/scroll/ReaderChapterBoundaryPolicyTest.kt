package io.legado.app.feature.reader.core.scroll

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderChapterBoundaryPolicyTest {
    @Test
    fun visualOverscrollIsDampedAndCapped() {
        assertEquals(0f, ReaderChapterBoundaryPolicy.visualOverscrollPx(0f, 3f), 0f)
        assertEquals(18f, ReaderChapterBoundaryPolicy.visualOverscrollPx(100f, 3f), 0.001f)
        assertEquals(108f, ReaderChapterBoundaryPolicy.visualOverscrollPx(1000f, 3f), 0.001f)
    }

    @Test
    fun switchUsesRawDragNotVisualOverscroll() {
        assertFalse(ReaderChapterBoundaryPolicy.shouldSwitchOnRelease(359f, 3f))
        assertTrue(ReaderChapterBoundaryPolicy.shouldSwitchOnRelease(360f, 3f))
    }

    @Test
    fun inverseConvertsVisualOffsetBackToRawDrag() {
        assertEquals(100f, ReaderChapterBoundaryPolicy.rawDragPxForOverscroll(18f), 0.001f)
        assertEquals(0f, ReaderChapterBoundaryPolicy.rawDragPxForOverscroll(-10f), 0f)
    }
}
