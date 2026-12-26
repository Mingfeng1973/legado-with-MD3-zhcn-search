package io.legado.app.ui.widget.image

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoDoubleTapTargetTest {

    @Test
    fun `reader preview uses half of max then max then reset`() {
        assertEquals(4f, photoDoubleTapTargetScale(1f, 8f), 0f)
        assertEquals(8f, photoDoubleTapTargetScale(4f, 8f), 0f)
        assertEquals(1f, photoDoubleTapTargetScale(8f, 8f), 0f)
    }

    @Test
    fun `photo dialog uses half of its own max`() {
        assertEquals(1.25f, photoDoubleTapTargetScale(1f, 2.5f), 0f)
        assertEquals(2.5f, photoDoubleTapTargetScale(1.25f, 2.5f), 0f)
    }

    @Test
    fun `invalid max falls back to fit`() {
        assertEquals(1f, photoDoubleTapTargetScale(1f, 0f), 0f)
    }
}
