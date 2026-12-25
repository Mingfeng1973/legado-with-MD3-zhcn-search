package io.legado.app.feature.reader.nativebody

/**
 * Lifetime and invalidation bridge for the PDF body View.
 *
 * Page bitmaps and the PDF renderer stay owned by the Compose host. The View only
 * reads the current viewport and cache through providers, so scrolling can notify it
 * directly instead of writing state that recomposes the whole reader.
 */
internal class ReaderNativePdfBridge {
    private var bodyView: ReaderNativePdfBodyView? = null

    fun attach(view: ReaderNativePdfBodyView) {
        bodyView = view
        view.invalidate()
    }

    fun detach(view: ReaderNativePdfBodyView) {
        if (bodyView === view) bodyView = null
    }

    fun invalidate() {
        bodyView?.invalidate()
    }
}
