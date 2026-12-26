package io.legado.app.feature.reader.core.scroll

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderSearchRevealPolicyTest {

    @Test
    fun `hit in lower third moves to upper third`() {
        assertEquals(
            -400f,
            ReaderSearchRevealPolicy.scrollOffsetToReveal(
                hitCenterY = 700f,
                contentTopY = 0f,
                contentBottomY = 900f,
                currentScrollOffset = 0f,
                minScrollOffset = -2000f,
            )!!,
            0.001f,
        )
    }

    @Test
    fun `hit inside safe viewport keeps current offset`() {
        assertNull(
            ReaderSearchRevealPolicy.scrollOffsetToReveal(
                hitCenterY = 500f,
                contentTopY = 0f,
                contentBottomY = 900f,
                currentScrollOffset = -12f,
                minScrollOffset = -2000f,
            )
        )
    }

    @Test
    fun `scroll offset is clamped to available content`() {
        assertEquals(
            -300f,
            ReaderSearchRevealPolicy.scrollOffsetToReveal(
                hitCenterY = 700f,
                contentTopY = 0f,
                contentBottomY = 900f,
                currentScrollOffset = 0f,
                minScrollOffset = -300f,
            )!!,
            0.001f,
        )
    }

    @Test
    fun `degenerate viewport does not move`() {
        assertNull(
            ReaderSearchRevealPolicy.scrollOffsetToReveal(
                hitCenterY = 700f,
                contentTopY = 0f,
                contentBottomY = 0f,
                currentScrollOffset = 0f,
                minScrollOffset = -1f,
            )
        )
    }

    @Test
    fun `hit above the viewport is pulled back into the upper third`() {
        assertEquals(
            -150f,
            ReaderSearchRevealPolicy.scrollOffsetToReveal(
                hitCenterY = -50f,
                contentTopY = 0f,
                contentBottomY = 900f,
                currentScrollOffset = -500f,
                minScrollOffset = -2000f,
            )!!,
            0.001f,
        )
    }

    @Test
    fun `revealing a hit never scrolls past the top of the page`() {
        assertEquals(
            0f,
            ReaderSearchRevealPolicy.scrollOffsetToReveal(
                hitCenterY = -700f,
                contentTopY = 0f,
                contentBottomY = 900f,
                currentScrollOffset = -900f,
                minScrollOffset = -2000f,
            )!!,
            0.001f,
        )
    }
}
