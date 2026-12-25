package io.legado.app.feature.reader.nativebody

import android.view.MotionEvent

/** Receives raw reader-body touches before the Compose UI tree sees them. */
internal interface ReaderNativeGestureSession {
    /**
     * Return true only when the session consumes the complete gesture stream.
     * Tap/selection callbacks must be delivered by the session; returning false passes
     * the event through to Compose unchanged.
     */
    fun onTouchEvent(event: MotionEvent): Boolean
}

/**
 * Dispatch point for the future native reader gesture kernel.
 *
 * The reader registers a session only for the continuous-scroll surface. Until the full
 * scroll/selection/bookmark/edge gesture arbiter is ported, no session is installed and
 * every event continues to the original Compose path.
 */
internal object ReaderNativeGestureRouter {
    private var activeSession: ReaderNativeGestureSession? = null

    fun install(session: ReaderNativeGestureSession) {
        activeSession = session
    }

    fun uninstall(session: ReaderNativeGestureSession) {
        if (activeSession === session) activeSession = null
    }

    fun dispatchTouchEvent(event: MotionEvent): Boolean =
        activeSession?.onTouchEvent(event) == true
}
