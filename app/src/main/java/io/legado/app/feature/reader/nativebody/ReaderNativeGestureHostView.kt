package io.legado.app.feature.reader.nativebody

import android.content.Context
import android.view.MotionEvent
import android.view.View

/**
 * Transparent native touch host for paged/curl modes.
 *
 * Rendering stays in Compose for now; only raw touch ownership moves to a View. The View
 * does not draw and has no accessibility role, so the host layout keeps page semantics.
 */
internal class ReaderNativeGestureHostView(context: Context) : View(context) {
    private var gestureHandler: ReaderNativeBodyGestureHandler? = null

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setGestureHandler(handler: ReaderNativeBodyGestureHandler?) {
        gestureHandler = handler
        isClickable = handler != null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handler = gestureHandler ?: return super.onTouchEvent(event)
        return handler.onTouchEvent(event, width, height)
    }
}
