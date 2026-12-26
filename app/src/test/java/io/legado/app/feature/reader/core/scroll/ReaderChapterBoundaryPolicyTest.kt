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

    @Test
    fun chapterStartRubberBandKeepsOriginalScale() {
        assertEquals(1f, ReaderChapterBoundaryPolicy.rubberBandScale(0f, 1000f), 0f)
        assertEquals(1.06f, ReaderChapterBoundaryPolicy.rubberBandScale(60f, 1000f), 0.001f)
        assertEquals(
            1f + ReaderChapterBoundaryPolicy.RUBBER_BAND_MAX_STRETCH,
            ReaderChapterBoundaryPolicy.rubberBandScale(500f, 1000f, atChapterEnd = false),
            0.001f,
        )
        assertEquals(1f, ReaderChapterBoundaryPolicy.rubberBandScale(50f, 0f), 0f)
    }

    @Test
    fun chapterEndRubberBandIsMoreVisibleAndCapped() {
        assertEquals(
            1.18f,
            ReaderChapterBoundaryPolicy.rubberBandScale(60f, 1000f, atChapterEnd = true),
            0.001f,
        )
        assertEquals(
            1f + ReaderChapterBoundaryPolicy.CHAPTER_END_RUBBER_BAND_MAX_STRETCH,
            ReaderChapterBoundaryPolicy.rubberBandScale(500f, 1000f, atChapterEnd = true),
            0.001f,
        )
    }
}
