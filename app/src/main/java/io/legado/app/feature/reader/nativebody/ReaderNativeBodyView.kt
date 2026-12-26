package io.legado.app.feature.reader.nativebody

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.legado.app.domain.model.TextProcessStyle
import io.legado.app.feature.reader.ScrollPageDrawCache
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.model.contentClipRect
import io.legado.app.feature.reader.core.scroll.ReaderChapterBoundaryPolicy
import io.legado.app.feature.reader.core.selection.ReaderSelection
import io.legado.app.feature.reader.core.selection.mergeSelectionBounds
import io.legado.app.feature.reader.drawScrollPageContent
import io.legado.app.feature.reader.isSearchResult
import io.legado.app.feature.reader.readerChapterEndBoundaryOffset

internal data class ReaderNativeBodyPalette(
    val selectionColor: Color,
    val readAloudColor: Color,
    val solidBackground: Color?,
    val castColorArgb: Int,
    val castVariantArgb: Int,
)

private data class ChapterRubberBand(
    val scaleY: Float,
    val pivotY: Float,
)

/**
 * Native body drawing shell for continuous scroll.
 *
 * The view owns invalidation and the Android View draw pass. Page geometry and feature
 * state are supplied by the reader host; visual elements reuse the existing page draw
 * helpers so the native kernel does not fork typography, decorations or highlight rules.
 * The fixed background and page chrome remain host layers until they move here.
 */
internal class ReaderNativeBodyView(
    context: Context,
    private val drawCache: ScrollPageDrawCache = ScrollPageDrawCache(28),
) : View(context) {
    private var scrollOffsetPx = 0f
    private var pagesProvider: (() -> List<ReaderPage>)? = null
    private var currentPageTopOffsetProvider: (() -> Float)? = null
    private var pageWindowProvider: (() -> ReaderPageWindow?)? = null
    private var activeSelection: ReaderSelection? = null
    private var selectionPreviewStyle: TextProcessStyle? = null
    private var palette: ReaderNativeBodyPalette? = null
    private var imageProvider: (ReaderElement.Image) -> Bitmap? = { null }
    private var gestureHandler: ReaderNativeBodyGestureHandler? = null
    private var chapterRubberBandActiveProvider: () -> Boolean = { false }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setPageLayoutProviders(
        pagesProvider: () -> List<ReaderPage>,
        currentPageTopOffsetProvider: () -> Float,
        pageWindowProvider: () -> ReaderPageWindow?,
    ) {
        this.pagesProvider = pagesProvider
        this.currentPageTopOffsetProvider = currentPageTopOffsetProvider
        this.pageWindowProvider = pageWindowProvider
        invalidate()
    }

    fun setGestureHandler(handler: ReaderNativeBodyGestureHandler?) {
        gestureHandler = handler
        isClickable = handler != null
    }

    /** 只有用户拖动/章边界回弹/跨章滑入期间才启用橡皮筋拉伸，定位跳转不算。 */
    fun setChapterRubberBandActiveProvider(provider: () -> Boolean) {
        chapterRubberBandActiveProvider = provider
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handler = gestureHandler ?: return super.onTouchEvent(event)
        return handler.onTouchEvent(event, width, height)
    }

    fun setScrollOffset(offsetPx: Float) {
        if (scrollOffsetPx == offsetPx) return
        scrollOffsetPx = offsetPx
        invalidate()
    }

    fun setSelection(selection: ReaderSelection?, previewStyle: TextProcessStyle?) {
        activeSelection = selection
        selectionPreviewStyle = previewStyle
        invalidate()
    }

    fun setPalette(palette: ReaderNativeBodyPalette) {
        this.palette = palette
        invalidate()
    }

    fun setImageProvider(provider: (ReaderElement.Image) -> Bitmap?) {
        imageProvider = provider
        invalidate()
    }

    fun redraw() {
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val currentPalette = palette ?: return
        val viewportHeight = height.toFloat()
        val renderPages = pagesProvider?.invoke().orEmpty()
        val currentPageTopOffsetPx = currentPageTopOffsetProvider?.invoke() ?: 0f
        val pageWindow = pageWindowProvider?.invoke()
        val placements = if (renderPages.isNotEmpty()) {
            ReaderNativeRenderPlan.placements(
                renderPages = renderPages,
                currentPageTopOffsetPx = currentPageTopOffsetPx,
                scrollOffsetPx = scrollOffsetPx,
                viewportHeightPx = viewportHeight,
            )
        } else {
            pageWindow?.let {
                ReaderNativeRenderPlan.placements(it, scrollOffsetPx, viewportHeight)
            }.orEmpty()
        }
        if (placements.isEmpty()) return

        val clip = pageWindow?.contentClipRect()
        if (clip != null) {
            canvas.save()
            canvas.clipRect(clip.left, clip.top, clip.right, clip.bottom)
        }
        try {
            val direction = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                LayoutDirection.Rtl
            } else {
                LayoutDirection.Ltr
            }
            val density = Density(resources.displayMetrics.density, resources.configuration.fontScale)
            CanvasDrawScope().draw(
                density,
                direction,
                ComposeCanvas(canvas),
                Size(width.toFloat(), viewportHeight),
            ) {
                for (placement in placements) {
                    val page = placement.page
                    val data = drawCache.ensure(page)
                    val selectedBounds = if (activeSelection != null || page.searchStart != null) {
                        data.textElements
                            .filter {
                                page.isSearchResult(it) ||
                                    activeSelection?.contains(it, page.id.chapterIndex) == true
                            }
                            .map(ReaderElement.Text::bounds)
                            .mergeSelectionBounds()
                    } else {
                        emptyList()
                    }
                    val rubberBand = chapterRubberBand(page, pageWindow, scrollOffsetPx)
                    withTransform({
                        translate(0f, placement.topPx)
                        if (rubberBand.scaleY != 1f) {
                            scale(
                                scaleX = 1f,
                                scaleY = rubberBand.scaleY,
                                pivot = Offset(0f, rubberBand.pivotY),
                            )
                        }
                    }) {
                        drawScrollPageContent(
                            page = page,
                            data = data,
                            selection = currentPalette.selectionColor,
                            readAloud = currentPalette.readAloudColor,
                            activeSelection = activeSelection,
                            selectedBounds = selectedBounds,
                            selectionPreviewStyle = selectionPreviewStyle,
                            solidBackground = currentPalette.solidBackground,
                            imageProvider = imageProvider,
                            castColorArgb = currentPalette.castColorArgb,
                            castVariantArgb = currentPalette.castVariantArgb,
                            visibleTopPx = -placement.topPx - ReaderNativeRenderPlan.VISIBLE_MARGIN_PX,
                            visibleBottomPx = viewportHeight - placement.topPx +
                                ReaderNativeRenderPlan.VISIBLE_MARGIN_PX,
                        )
                    }
                }
            }
        } finally {
            if (clip != null) canvas.restore()
        }
    }

    /**
     * 章末/章首阻力时给当前页一点纵向”橡皮筋“拉伸：越被往外拉，行距越像被拉大。
     * 拉伸系数只由越界量和实时 scrollOffset 推导，回弹动画归零后行距自然恢复。
     */
    private fun chapterRubberBand(
        page: ReaderPage,
        window: ReaderPageWindow?,
        scrollOffsetPx: Float,
    ): ChapterRubberBand {
        if (!chapterRubberBandActiveProvider()) return ChapterRubberBand(1f, 0f)
        val current = window?.current ?: return ChapterRubberBand(1f, 0f)
        if (page.id != current.id || page.isPlaceholder) return ChapterRubberBand(1f, 0f)
        val viewport = (page.contentBottomPx - page.contentTopPx).coerceAtLeast(1f)
        val atChapterStart =
            window.previous == null || window.previous?.id?.chapterIndex != page.id.chapterIndex
        // 与手势层共用真实的章末阻力边界：本章最后一页较短时，页窗的下一槽仍可能是
        // 本章末页而不是下一章，只比较 chapterIndex 会漏掉这种章末上拉。
        val endBoundary = readerChapterEndBoundaryOffset(window, page, viewport)
        val endOverscroll = if (!endBoundary.isNaN()) {
            (endBoundary - scrollOffsetPx).coerceAtLeast(0f)
        } else {
            0f
        }
        val startOverscroll = if (atChapterStart) {
            scrollOffsetPx.coerceAtLeast(0f)
        } else {
            0f
        }
        val overscroll = maxOf(endOverscroll, startOverscroll)
        if (overscroll <= 0f) return ChapterRubberBand(1f, 0f)

        val boostChapterEnd = endOverscroll >= startOverscroll
        return ChapterRubberBand(
            scaleY = ReaderChapterBoundaryPolicy.rubberBandScale(
                overscroll,
                viewport,
                atChapterEnd = boostChapterEnd,
            ),
            pivotY = if (boostChapterEnd) page.scrollExtentPx else 0f,
        )
    }
}
