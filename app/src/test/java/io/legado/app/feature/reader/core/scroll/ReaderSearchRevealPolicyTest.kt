package io.legado.app.feature.reader.core.scroll

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderSearchRevealPolicyTest {

    @Test
    fun `hit in lower third moves to upper third`() {
        assertEquals(
            -400f,
            ReaderSearchRevealPolicy.scrollOffsetForLowerThirdHit(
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
    fun `hit above lower third keeps current offset`() {
        assertNull(
            ReaderSearchRevealPolicy.scrollOffsetForLowerThirdHit(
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
            ReaderSearchRevealPolicy.scrollOffsetForLowerThirdHit(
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
            ReaderSearchRevealPolicy.scrollOffsetForLowerThirdHit(
                hitCenterY = 700f,
                contentTopY = 0f,
                contentBottomY = 0f,
                currentScrollOffset = 0f,
                minScrollOffset = -1f,
            )
        )
    }
}
