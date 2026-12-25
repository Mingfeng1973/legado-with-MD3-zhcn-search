package io.legado.app.feature.reader.nativebody

import androidx.compose.runtime.MutableFloatState
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Connects the existing Compose scroll state to the native body View without routing
 * scroll offset through composition or recomposition.
 */
internal class ReaderNativeBodyBridge {
    private var bodyView: ReaderNativeBodyView? = null
    private var latestScrollOffsetPx = 0f

    fun attach(view: ReaderNativeBodyView) {
        bodyView = view
        view.setScrollOffset(latestScrollOffsetPx)
    }

    fun detach(view: ReaderNativeBodyView) {
        if (bodyView === view) bodyView = null
    }

    fun setScrollOffset(offsetPx: Float) {
        latestScrollOffsetPx = offsetPx
        bodyView?.setScrollOffset(offsetPx)
    }

    /** Async image / text-background completion has no Compose draw read to invalidate the View. */
    fun redraw() {
        bodyView?.redraw()
    }
}

/**
 * Writes the existing Compose offset state and immediately notifies the native View.
 * Keeping the state write preserves selection, read-aloud and accessibility geometry while
 * the native View gets a direct invalidation for each scroll frame.
 */
internal class ReaderNativeScrollOffsetDelegate(
    private val state: MutableFloatState,
    private val bridge: ReaderNativeBodyBridge,
) : ReadWriteProperty<Any?, Float> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): Float = state.floatValue

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
        state.floatValue = value
        bridge.setScrollOffset(value)
    }
}
