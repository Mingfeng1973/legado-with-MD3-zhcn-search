package io.legado.app.feature.reader.nativebody

import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderNativeRenderPlanTest {
    @Test
    fun placementKeepsCurrentPageAtScrollOffset() {
        val pages = listOf(page(0, 100f), page(1, 200f), page(2, 300f))
        val placements = ReaderNativeRenderPlan.placements(
            renderPages = pages,
            currentPageTopOffsetPx = 100f,
            scrollOffsetPx = -50f,
            viewportHeightPx = 150f,
        )
        assertEquals(listOf(1), placements.map { it.page.id.pageIndex })
        assertEquals(-50f, placements.single().topPx, 0f)
    }

    @Test
    fun placementDrawsNeighbouringPagesThatTouchViewport() {
        val pages = listOf(page(0, 100f), page(1, 200f), page(2, 300f))
        val placements = ReaderNativeRenderPlan.placements(
            renderPages = pages,
            currentPageTopOffsetPx = 100f,
            scrollOffsetPx = -150f,
            viewportHeightPx = 150f,
        )
        assertEquals(listOf(1, 2), placements.map { it.page.id.pageIndex })
        assertEquals(-150f, placements[0].topPx, 0f)
        assertEquals(50f, placements[1].topPx, 0f)
    }

    @Test
    fun windowFallbackPositionsPreviousAboveCurrent() {
        val previous = page(0, 80f)
        val current = page(1, 100f)
        val window = io.legado.app.feature.reader.core.model.ReaderPageWindow(
            previous = previous,
            current = current,
        )
        val placements = ReaderNativeRenderPlan.placements(
            window = window,
            scrollOffsetPx = 0f,
            viewportHeightPx = 100f,
        )
        assertTrue(placements.any { it.page.id == current.id && it.topPx == 0f })
        assertTrue(placements.none { it.page.id == previous.id })
    }

    private fun page(pageIndex: Int, extentPx: Float) = ReaderPage(
        id = ReaderPageId(0, pageIndex),
        chapterTitle = "",
        text = "",
        widthPx = 100,
        heightPx = extentPx.toInt(),
        contentTopPx = 0f,
        contentBottomPx = extentPx,
        elements = emptyList(),
        revision = 0L,
        scrollExtentPx = extentPx,
    )
}
