package io.legado.app.feature.reader

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.feature.reader.core.gesture.ReaderEdgeBrightness
import io.legado.app.feature.reader.core.gesture.ReaderTapAction
import io.legado.app.feature.reader.core.gesture.ReaderTapActionGrid
import io.legado.app.feature.reader.core.model.FlingTuning
import io.legado.app.feature.reader.core.model.PdfContinuousGeometry
import io.legado.app.feature.reader.core.transition.ReaderAutoPagePolicy
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection
import io.legado.app.model.localBook.PdfPageRenderer
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val LONG_PRESS_TIMEOUT_MS = 600L
private const val TAP_SLOP_PX = 12f
private const val DOUBLE_TAP_INTERVAL_MS = 320L
private const val BASE_RENDER_SCALE = 1f
private const val PREVIEW_RENDER_SCALE = 0.5f
private const val QUICK_RENDER_SCALE = 0.25f
private const val QUICK_PREFETCH_EXTRA_PAGES = 2
private const val DETAIL_RENDER_SCALE = 1.25f
// Thumbnails are 1/16 of a full page's pixels. Keep a wider ring than the full-page
// cache so a page whose full bitmap was evicted still has something to draw when the
// reader scrolls back up. Without this, normal downward reading pre-renders full pages
// without thumbnails and reverse scrolling hits a blank placeholder.
private const val MAX_PREVIEW_CACHED_PAGES = 48
private const val CACHE_KEEP_RADIUS = 2
private const val PREFETCH_IDLE_DELAY_MS = 48L
// A host pageIndex change that is not user navigation (menu/TOC/progress) can be a
// transient window while the host re-paginates an adjacent PDF chapter. Require the
// requested page to stay stable before treating it as a jump target.
private const val HOST_ANCHOR_SETTLE_MS = 800L
private const val INITIAL_MEASURE_RADIUS = 2
private const val PAGE_ASPECT_BATCH_SIZE = 16
private const val MIN_BASE_CACHE_BUDGET_BYTES = 32L * 1024 * 1024
private const val MAX_BASE_CACHE_BUDGET_BYTES = 80L * 1024 * 1024
// Geometry shared with the reader's annotation FAB (AnnotationDrawer): it is 32dp
// square at end=12dp, bottom=44dp, and moves to bottom=320dp when its panel opens.
// The PDF lock button matches that size and sits 8dp above it on the same axis.
private val HorizontalLockButtonSize = 32.dp
private val HorizontalLockButtonEnd = 12.dp
private val HorizontalLockButtonBottom = 84.dp
private val HorizontalLockButtonBottomExpanded = 360.dp

private data class ContinuousPdfTile(
    val bitmap: Bitmap,
    val pageIndex: Int,
    val region: Rect,
    val widthPx: Float,
)

/**
 * 连续 PDF 阅读画布（第一阶段）。
 *
 * 整份文档按统一页宽纵向堆叠为一列，缩放和横向/纵向滚动共享同一组状态，
 * 跨页没有翻页动画。触摸期间只变换已有位图；页面基础位图和放大后的局部
 * 细节块由 [PdfPageRenderer] 在 IO 线程异步渲染，渲染完成前绝不阻塞手势。
 *
 * @param pageIndex 宿主阅读位置对应的 PDF 页；外部跳页/进度变化时用于定位。
 * @param onPageChanged 视口中心页变化时回调，用于同步进度和页码。
 */
@Composable
fun PdfContinuousReaderSurface(
    book: Book,
    pageIndex: Int,
    tapActionGrid: ReaderTapActionGrid,
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color.Black,
    contentPaddingLeft: Int = 0,
    contentPaddingTop: Int = 0,
    contentPaddingRight: Int = 0,
    contentPaddingBottom: Int = 0,
    autoPageActive: Boolean = false,
    autoPagePaused: Boolean = false,
    annotationPanelExpanded: Boolean = false,
    autoReadSpeedSeconds: Int = 60,
    onAutoPageStop: () -> Unit = {},
    canAutoPageTurn: () -> Boolean = { true },
    externalPageTurns: kotlinx.coroutines.flow.Flow<ReaderTurnDirection>? = null,
    onTapAction: (ReaderTapAction) -> Unit = {},
    onPageChanged: (Int) -> Unit = {},
    onPageBoundary: (ReaderTurnDirection) -> Unit = {},
    onLongPress: (pageIndex: Int, offset: Offset) -> Unit = { _, _ -> },
    onInteraction: () -> Unit = {},
    edgeBrightnessEnabled: Boolean = true,
    onBrightnessStart: () -> Int = { 100 },
    onBrightnessPreview: (Int) -> Unit = {},
    onBrightnessCommit: (Int) -> Unit = {},
    onBrightnessCancel: (Int) -> Unit = {},
) {
    var viewport by remember { mutableStateOf(Size.Zero) }
    var renderer by remember(book.bookUrl) { mutableStateOf<PdfPageRenderer?>(null) }
    var failed by remember(book.bookUrl) { mutableStateOf(false) }
    var pageCount by remember(book.bookUrl) { mutableIntStateOf(0) }
    var aspects by remember(book.bookUrl) { mutableStateOf(FloatArray(0)) }
    var pageSizes by remember(book.bookUrl) { mutableStateOf<Array<PdfPageRenderer.SizeF?>>(emptyArray()) }
    var renderTick by remember(book.bookUrl) { mutableIntStateOf(0) }
    var baseTick by remember(book.bookUrl) { mutableIntStateOf(0) }

    val safeBounds = remember(
        viewport,
        contentPaddingLeft,
        contentPaddingTop,
        contentPaddingRight,
        contentPaddingBottom,
    ) {
        PdfContinuousGeometry.contentBounds(
            viewport,
            contentPaddingLeft,
            contentPaddingTop,
            contentPaddingRight,
            contentPaddingBottom,
        )
    }

    // Base bitmaps are sized to this width. When the window width changes (rotation),
    // old bitmaps must not be stretched; they are cleared and re-rendered at the new width.
    var cacheWidthPx by remember(book.bookUrl) { mutableFloatStateOf(0f) }

    val latestTapActionGrid by rememberUpdatedState(tapActionGrid)
    val latestOnTapAction by rememberUpdatedState(onTapAction)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnInteraction by rememberUpdatedState(onInteraction)
    val latestOnPageChanged by rememberUpdatedState(onPageChanged)
    val latestAutoPageStop by rememberUpdatedState(onAutoPageStop)
    val latestCanAutoPageTurn by rememberUpdatedState(canAutoPageTurn)
    val latestOnPageBoundary by rememberUpdatedState(onPageBoundary)

    // Owned by the composition (main thread). Bitmaps are only added/removed on main; IO
    // returns a finished bitmap and cancellation recycles it instead of mutating the cache.
    val baseCache = remember(book.bookUrl) { mutableMapOf<Int, Bitmap>() }
    // Low-cost, blurred previews for pages outside the full-resolution worker's
    // priority queue. They are replaced by base bitmaps when those arrive.
    val previewCache = remember(book.bookUrl) { mutableMapOf<Int, Bitmap>() }
    var scrollingDirection by remember(book.bookUrl) { mutableIntStateOf(0) }
    var userInteracting by remember(book.bookUrl) { mutableStateOf(false) }
    // Optional horizontal lock for sideways panned PDFs: reading is vertical, so a
    // diagonal swipe must not shift the page left/right. Pinch zoom still works while
    // locked, and unlocking restores ordinary panning.
    var horizontalPanLocked by rememberSaveable(book.bookUrl) { mutableStateOf(false) }
    // The lock button is anchored relative to the annotation FAB rather than to the
    // content padding: when the annotation panel is open, the FAB moves to bottom=320dp
    // and this button moves with it so the panel cannot cover it.
    val lockButtonBottomDp = if (annotationPanelExpanded) {
        HorizontalLockButtonBottomExpanded
    } else {
        HorizontalLockButtonBottom
    }
    // Pixels for the lock button. Computed in composition so the pointerInput block can
    // exclude its hit area without reading LocalDensity from a non-composable scope.
    val lockButtonDensity = LocalDensity.current
    val lockButtonSizePx = with(lockButtonDensity) { HorizontalLockButtonSize.toPx() }
    val lockButtonEndPx = with(lockButtonDensity) { HorizontalLockButtonEnd.toPx() }
    val lockButtonBottomPx = with(lockButtonDensity) { lockButtonBottomDp.toPx() }
    val latestLockButtonSizePx = rememberUpdatedState(lockButtonSizePx)
    val latestLockButtonEndPx = rememberUpdatedState(lockButtonEndPx)
    val latestLockButtonBottomPx = rememberUpdatedState(lockButtonBottomPx)
    val latestViewport = rememberUpdatedState(viewport)
    val baseCacheBudgetBytes = remember(book.bookUrl) {
        // Keep enough full-width pages to cover the visible range plus several prefetched
        // pages, without taking a fixed large share of a small device heap.
        (Runtime.getRuntime().maxMemory() / 6L).coerceIn(
            MIN_BASE_CACHE_BUDGET_BYTES,
            MAX_BASE_CACHE_BUDGET_BYTES,
        )
    }
    var detailTile by remember(book.bookUrl) { mutableStateOf<ContinuousPdfTile?>(null) }
    // Declared before the measurement/rendering workers and the host-anchor effect so
    // they can consult whether the reader is currently moving.
    val animationScope = rememberCoroutineScope()
    val edgeBrightnessDensity = LocalDensity.current
    val edgeBrightnessWidthPx = with(edgeBrightnessDensity) {
        ReaderEdgeBrightness.EDGE_WIDTH_DP.dp.toPx()
    }
    val edgeBrightnessSlopPx = with(edgeBrightnessDensity) { 20.dp.toPx() }
    val edgeBrightnessHud = remember { mutableStateOf<Int?>(null) }
    val latestEdgeBrightnessEnabled = rememberUpdatedState(edgeBrightnessEnabled)
    val latestBrightnessStart = rememberUpdatedState(onBrightnessStart)
    val latestBrightnessPreview = rememberUpdatedState(onBrightnessPreview)
    val latestBrightnessCommit = rememberUpdatedState(onBrightnessCommit)
    val latestBrightnessCancel = rememberUpdatedState(onBrightnessCancel)
    val motionJob = remember(book.bookUrl) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Page sizes measured while the user is moving are applied to the column layout only
    // after motion stops, together with a scroll compensation (see applyPending... below).
    val pendingMeasuredSizes = remember(book.bookUrl) { mutableMapOf<Int, PdfPageRenderer.SizeF>() }

    LaunchedEffect(book.bookUrl) {
        val created = withContext(Dispatchers.IO) {
            runCatching { PdfPageRenderer(book) }.getOrNull()
        }
        if (created == null || !created.isReady) {
            runCatching { created?.close() }
            renderer = null
            failed = true
            return@LaunchedEffect
        }
        renderer = created
        try {
            awaitCancellation()
        } finally {
            renderer = null
            runCatching { created.close() }
        }
    }

    LaunchedEffect(renderer, book.bookUrl) {
        val current = renderer ?: return@LaunchedEffect
        failed = false
        val count = withContext(Dispatchers.IO) {
            runCatching { current.pageCount() }.getOrDefault(0)
        }
        pageCount = count
        if (count <= 0) {
            aspects = FloatArray(0)
            failed = true
            return@LaunchedEffect
        }
        // Large PDFs can have hundreds or thousands of pages. Opening every page just to
        // read its size slows first paint substantially. Start with the requested page and
        // nearby pages, publish that layout immediately, then fill the remaining aspects
        // in bounded batches on the IO dispatcher. Unmeasured pages use the default aspect
        // until their real size is available.
        val measuredSizes = arrayOfNulls<PdfPageRenderer.SizeF>(count)
        val initialAspects = FloatArray(count) {
            PdfContinuousGeometry.DEFAULT_PAGE_ASPECT
        }
        val requested = pageIndex.coerceIn(0, count - 1)
        val initialIndexes = buildList {
            add(requested)
            for (distance in 1..INITIAL_MEASURE_RADIUS) {
                if (requested - distance >= 0) add(requested - distance)
                if (requested + distance < count) add(requested + distance)
            }
        }.distinct()
        val measuredInitial = withContext(Dispatchers.IO) {
            val results = arrayOfNulls<PdfPageRenderer.SizeF>(count)
            initialIndexes.forEach { index ->
                val size = runCatching { current.pageSize(index) }.getOrNull()
                results[index] = size
            }
            results
        }
        val nextSizesAfterInitial = pageSizes.copyOf()
        if (nextSizesAfterInitial.size != count) {
            // First publish: use what we just measured, then background worker fills the rest.
            for (index in initialIndexes) {
                val size = measuredInitial[index]
                measuredSizes[index] = size
                if (size != null && size.width > 0f) {
                    initialAspects[index] = size.height / size.width
                }
            }
            pageSizes = measuredSizes
            aspects = initialAspects
        } else {
            // A render already measured more pages while opening. Do not replace those
            // results with defaults; only add the initial neighborhood.
            val nextAspects = aspects.copyOf()
            for (index in initialIndexes) {
                val size = measuredInitial[index] ?: continue
                if (size.width <= 0f) continue
                nextSizesAfterInitial[index] = size
                nextAspects[index] = size.height / size.width
            }
            pageSizes = nextSizesAfterInitial
            aspects = nextAspects
        }
        // Complete the remaining page aspects in background batches, coalescing updates so
        // each batch invalidates layout once instead of once per page.
        val pendingIndexes = (0 until count).filter { it !in initialIndexes }
        if (pendingIndexes.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (batch in pendingIndexes.chunked(PAGE_ASPECT_BATCH_SIZE)) {
                    // Bulk measurement shares the renderer lock with page rendering and its
                    // results reshape the page column. Do not run it while the reader is
                    // dragging or coasting: that both delayed renders and (v55) moved the
                    // visible page several pages because layout changes during motion were
                    // not compensated. Let worker renders and input handling interleave
                    // with bulk measuring while idle.
                    while (userInteracting || motionJob.value?.isActive == true) {
                        delay(48)
                    }
                    delay(16)
                    val batchResults = arrayOfNulls<PdfPageRenderer.SizeF>(count)
                    batch.forEach { index ->
                        batchResults[index] = runCatching { current.pageSize(index) }.getOrNull()
                    }
                    withContext(Dispatchers.Main) {
                        // Store only. The idle watcher (applyPendingMeasuredSizes) merges
                        // into the CURRENT arrays and compensates scroll in one snapshot,
                        // so a batch can neither overwrite the render worker's discoveries
                        // nor reshape the column under an active gesture.
                        batch.forEach { index ->
                            val size = batchResults[index]
                            if (size != null && size.width > 0f && size.height > 0f) {
                                pendingMeasuredSizes[index] = size
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(book.bookUrl) {
        onDispose {
            baseCache.values.forEach { runCatching { it.recycle() } }
            baseCache.clear()
            previewCache.values.forEach { runCatching { it.recycle() } }
            previewCache.clear()
            detailTile?.bitmap?.let { runCatching { it.recycle() } }
            detailTile = null
        }
    }

    val layout = remember(aspects, safeBounds.width) {
        PdfContinuousGeometry.layout(aspects, safeBounds.width)
    }

    // Hand gestures must not be cancelled by background page-size measurement: the
    // measured aspect batches reorganise the layout several times while a large PDF
    // opens. Reading the latest layout each loop keeps one stable touch/fling coroutine.
    val latestGestureLayout = rememberUpdatedState(layout)
    val latestGestureBounds = rememberUpdatedState(safeBounds)

    var zoom by remember(book.bookUrl) { mutableFloatStateOf(1f) }
    var scroll by remember(book.bookUrl) { mutableStateOf(Offset.Zero) }
    var externalAnchor by remember(book.bookUrl) { mutableStateOf<Int?>(pageIndex.takeIf { it >= 0 }) }
    var lastReportedCenter by remember(book.bookUrl) { mutableIntStateOf(-1) }
    var hasHostPage by remember(book.bookUrl) { mutableStateOf(pageIndex >= 0) }
    var anchorReady by remember(book.bookUrl) { mutableStateOf(false) }
    var pendingHostAnchor by remember(book.bookUrl) { mutableStateOf<Int?>(null) }
    // Pages this canvas reported recently (page -> uptime). The host echoes those pages
    // back on `pageIndex` after a lag; if the user has already scrolled past them, that
    // echo is not a navigation request. Cleared when the menu opens so an explicit
    // jump to a just-visited page still works.
    val recentlyReported = remember(book.bookUrl) { mutableMapOf<Int, Long>() }
    // Aspects reference committed together with a compensated scroll position.
    var precompensatedAspects by remember(book.bookUrl) { mutableStateOf<FloatArray?>(null) }

    // The host position is a one-shot target: center that page top after layout is ready.
    // Our own onPageChanged callbacks update lastReportedCenter first, so they do not re-anchor.
    LaunchedEffect(layout, safeBounds, externalAnchor) {
        val target = externalAnchor ?: return@LaunchedEffect
        if (layout.pageCount <= 0) return@LaunchedEffect
        val safeTarget = target.coerceIn(0, layout.pageCount - 1)
        lastReportedCenter = safeTarget
        recentlyReported.clear()
        // Put the middle of the target page on the reading line. Short pages then sit
        // around the line instead of being pushed off-screen; clamping covers first/last.
        val lineY = safeBounds.top + safeBounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val centeredX = PdfContinuousGeometry.maxScroll(zoom, layout, safeBounds).x / 2f
        scroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(safeTarget, 0.5f),
            screenY = lineY,
            layout = layout,
            zoom = zoom,
            bounds = safeBounds,
            preservedScrollX = centeredX,
        )
        anchorReady = true
        externalAnchor = null
        renderTick++
    }
    // Clamp asynchronously when zoom changes without subscribing composition to every
    // pinch frame (snapshotFlow observes state outside composition).
    LaunchedEffect(safeBounds, layout) {
        snapshotFlow { zoom }.collect { z ->
            scroll = PdfContinuousGeometry.clampScroll(scroll, layout, z, safeBounds)
        }
    }
    // Also restart when the page layout becomes available. A host may report a real
    // page while aspect measurement is still running; without layout.pageCount the
    // initial anchor effect would never mark the canvas ready and rendering would stall.
    //
    // The host window echoes the canvas's own reported page back (pageIndex prop) and,
    // while a PDF chapter is re-paginated after a boundary crossing, it also publishes
    // transient pages that stream in from the start of the new chapter. Treating those
    // as jump targets yanked the view several pages away (35 -> teens, 95 -> 89) and
    // changed the page the canvas then reported, making the jump stick. Only honour an
    // external target immediately while the reader menu is open (explicit navigation);
    // otherwise require the requested page to be stable and the user to be idle.
    LaunchedEffect(pageIndex, layout.pageCount, autoPagePaused) {
        if (pageIndex < 0) return@LaunchedEffect
        hasHostPage = true
        if (layout.pageCount <= 0) return@LaunchedEffect
        val target = pageIndex.coerceIn(0, layout.pageCount - 1)
        val current = PdfContinuousGeometry.currentPage(layout, zoom, scroll, safeBounds)
        val moving = userInteracting || motionJob.value?.isActive == true
        if (target == lastReportedCenter || target == current) {
            pendingHostAnchor = null
            if (externalAnchor == null) anchorReady = true
            return@LaunchedEffect
        }
        if (autoPagePaused) {
            pendingHostAnchor = null
            recentlyReported.clear()
            externalAnchor = target
            return@LaunchedEffect
        }
        val reportedAt = recentlyReported[target]
        val isEcho = reportedAt != null &&
            android.os.SystemClock.uptimeMillis() - reportedAt <= HOST_ANCHOR_SETTLE_MS * 4
        if (isEcho) {
            // A stale window echoing a page we already showed. Our own current position
            // is newer; do not yank the canvas back to it.
            pendingHostAnchor = null
            return@LaunchedEffect
        }
        if (moving) {
            // The host window lags behind fast scrolling. The user's own scroll position
            // wins while the finger or fling is active; once it settles the canvas
            // reports its own page again.
            pendingHostAnchor = null
            return@LaunchedEffect
        }
        pendingHostAnchor = target
        // Let the host window settle before treating its page as a jump. A gesture
        // cancels pendingHostAnchor (pointer down); pageIndex changes restart the effect.
        while (currentCoroutineContext().isActive && pendingHostAnchor == target) {
            delay(HOST_ANCHOR_SETTLE_MS)
            if (pendingHostAnchor != target) break
            val stillIdle = !userInteracting && motionJob.value?.isActive != true
            if (!stillIdle) continue
            val currentNow = PdfContinuousGeometry.currentPage(layout, zoom, scroll, safeBounds)
            if (target != currentNow && target != lastReportedCenter) {
                externalAnchor = target
            }
            pendingHostAnchor = null
        }
        if (pendingHostAnchor == target) pendingHostAnchor = null
    }

    // Rotation / inset changes alter page widths and heights. Preserve the page point at
    // the reading line instead of keeping raw scroll pixels from the old layout.
    var drawnLayout by remember(book.bookUrl) { mutableStateOf<PdfContinuousGeometry.Layout?>(null) }
    var drawnBounds by remember(book.bookUrl) { mutableStateOf<Rect?>(null) }
    // Merge pending page-size measurements into the layout while NOT moving, and move
    // the scroll position in the same snapshot so the page under the reading line does
    // not shift. Applying sizes during a gesture is what made the screen jump several
    // pages (and blank out) when a background measurement batch landed mid-drag.
    fun applyPendingMeasuredSizes() {
        if (pendingMeasuredSizes.isEmpty()) return
        val bounds = latestGestureBounds.value
        val currentLayout = latestGestureLayout.value
        // Rotation / inset changes are handled by the layout/bounds anchor effect.
        if (drawnBounds == null || drawnBounds != bounds) return
        if (externalAnchor != null || currentLayout.pageCount == 0) return
        if (userInteracting || motionJob.value?.isActive == true) return
        val nextSizes = pageSizes.copyOf()
        val nextAspects = aspects.copyOf()
        var changed = false
        pendingMeasuredSizes.forEach { (index, size) ->
            if (index in nextSizes.indices && index in nextAspects.indices &&
                size.width > 0f && size.height > 0f
            ) {
                if (nextSizes[index] == null) nextSizes[index] = size
                val aspect = size.height / size.width
                if (kotlin.math.abs(nextAspects[index] - aspect) > 0.002f) {
                    nextAspects[index] = aspect
                    changed = true
                }
            }
        }
        pendingMeasuredSizes.clear()
        pageSizes = nextSizes
        if (!changed) return
        val newLayout = PdfContinuousGeometry.layout(nextAspects, bounds.width)
        if (newLayout.pageCount != currentLayout.pageCount) return
        val lineY = bounds.top + bounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val anchor = PdfContinuousGeometry.verticalAnchorAt(
            lineY, currentLayout, zoom, scroll, bounds,
        ) ?: PdfContinuousGeometry.currentPage(currentLayout, zoom, scroll, bounds)
            ?.let { PdfContinuousGeometry.VerticalAnchor(it, 0.5f) }
        if (anchor != null) {
            scroll = PdfContinuousGeometry.scrollForVerticalAnchor(
                anchor = anchor,
                screenY = lineY,
                layout = newLayout,
                zoom = zoom,
                bounds = bounds,
                preservedScrollX = scroll.x,
            )
        }
        // Mark this aspects array as already compensated so the layout effect below does
        // not anchor a second time using the updated scroll.
        precompensatedAspects = nextAspects
        aspects = nextAspects
    }
    LaunchedEffect(book.bookUrl) {
        while (currentCoroutineContext().isActive) {
            delay(64)
            applyPendingMeasuredSizes()
        }
    }

    LaunchedEffect(layout, safeBounds) {
        val oldLayout = drawnLayout
        val oldBounds = drawnBounds
        drawnLayout = layout
        drawnBounds = safeBounds
        if (precompensatedAspects === aspects) {
            // Scroll was already compensated in the same snapshot as this aspects array.
            // Still record the drawn layout/bounds so a later change anchors from it.
            precompensatedAspects = null
            renderTick++
            return@LaunchedEffect
        }
        if (oldLayout == null || oldLayout.pageCount == 0 || layout.pageCount == 0) {
            return@LaunchedEffect
        }
        if (oldLayout === layout && oldBounds == safeBounds) return@LaunchedEffect
        if (externalAnchor != null) return@LaunchedEffect
        // A background page-size measurement batch can land while the reader is already
        // dragging or coasting. Every changed height above the viewport shifts the
        // content under the same scroll offset; skipping the compensation while moving
        // (v55) made the canvas jump several pages and flash uncached placeholders in
        // the middle of a fling. Always convert the reading line to the new layout so
        // the visible page point stays put; this only compensates coordinates and
        // neither cancels the gesture nor the fling (motion is cancelled on bounds
        // change above).
        val lineY = safeBounds.top + safeBounds.height * PdfContinuousGeometry.READING_LINE_FRACTION
        val oldLineY = oldBounds?.let { old ->
            old.top + old.height * PdfContinuousGeometry.READING_LINE_FRACTION
        } ?: lineY
        val anchor = if (oldBounds != null) {
            PdfContinuousGeometry.verticalAnchorAt(
                oldLineY, oldLayout, zoom, scroll, oldBounds,
            )
        } else null
        val fallback = PdfContinuousGeometry.currentPage(
            oldLayout, zoom, scroll, oldBounds ?: safeBounds,
        )?.let { PdfContinuousGeometry.VerticalAnchor(it, 0.5f) }
        val target = anchor ?: fallback ?: return@LaunchedEffect
        val centeredX = PdfContinuousGeometry.maxScroll(zoom, layout, safeBounds).x / 2f
        scroll = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = target,
            screenY = lineY,
            layout = layout,
            zoom = zoom,
            bounds = safeBounds,
            preservedScrollX = centeredX,
        )
        renderTick++
    }


    // A changed aspect layout is a background measurement result, not a viewport
    // change. Cancelling the fling here made the screen jump every time a 16-page
    // measurement batch landed. Only a real bounds/rotation change stops motion.
    LaunchedEffect(safeBounds) {
        motionJob.value?.cancel()
    }

    // Click / key / auto-reader page turns slide the same continuous canvas one page at a
    // time instead of going through the host page-table swap (which remounts and jumps).
    fun smoothScrollToPage(targetPage: Int) {
        if (layout.pageCount <= 0) return
        val from = scroll
        val target = targetPage.coerceIn(0, layout.pageCount - 1)
        val to = PdfContinuousGeometry.scrollForVerticalAnchor(
            anchor = PdfContinuousGeometry.VerticalAnchor(target, 0f),
            screenY = safeBounds.top,
            layout = layout,
            zoom = zoom,
            bounds = safeBounds,
            preservedScrollX = scroll.x,
        )
        if (to == from) return
        motionJob.value?.cancel()
        motionJob.value = animationScope.launch {
            try {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                ) { fraction, _ ->
                    scroll = Offset(
                        from.x + (to.x - from.x) * fraction,
                        from.y + (to.y - from.y) * fraction,
                    )
                }
            } finally {
                renderTick++
            }
        }
    }
    fun currentPageForMotion(): Int =
        PdfContinuousGeometry.currentPage(layout, zoom, scroll, safeBounds) ?: 0
    fun turnPageInCanvas(direction: ReaderTurnDirection) {
        val current = currentPageForMotion()
        val target = if (direction == ReaderTurnDirection.NEXT) current + 1 else current - 1
        if (target !in 0 until layout.pageCount) {
            latestOnPageBoundary(direction)
            return
        }
        smoothScrollToPage(target)
    }
    val latestTurnPage = rememberUpdatedState<(ReaderTurnDirection) -> Unit> { direction ->
        turnPageInCanvas(direction)
    }
    LaunchedEffect(externalPageTurns) {
        externalPageTurns?.collect { direction -> latestTurnPage.value(direction) }
    }

    // Automatic page turns follow the host's existing reader policy. While zoomed the page
    // stays still so the enlarged area can be read; the menu can stop auto read at any time.
    // derivedStateOf reads scroll/zoom only when the auto-reader loop asks; using
    // rememberUpdatedState(zoom/scroll) here would subscribe composition to every frame.
    val autoZoom = remember { derivedStateOf { zoom } }
    val autoScroll = remember { derivedStateOf { scroll } }
    LaunchedEffect(autoPageActive, autoPagePaused, autoReadSpeedSeconds, layout, safeBounds) {
        if (!autoPageActive || autoPagePaused) return@LaunchedEffect
        val duration = ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds)
        while (true) {
            delay(duration)
            val current = PdfContinuousGeometry.currentPage(
                layout, autoZoom.value, autoScroll.value, safeBounds,
            ) ?: continue
            if (autoZoom.value > 1f + 0.02f) continue
            if (current >= layout.pageCount - 1 || !latestCanAutoPageTurn()) {
                latestAutoPageStop()
                break
            }
            smoothScrollToPage(current + 1)
        }
    }

    // Persistent rendering worker. One PDF renderer is shared by every request; the
    // worker must promise forward progress for each selected page. Pages go through
    // two reusable stages: a cheap thumbnail (quickPreviewCache) and a full-resolution
    // base bitmap (baseCache). A page is selected for a stage only if that stage does
    // not already contain it and it is not currently being rendered at that stage.
    val latestLayout = rememberUpdatedState(layout)
    // Do not key this worker on `layout`: background page-size measurement publishes a
    // new aspects array in batches, and a keyed effect would cancel the in-flight PDF
    // render every batch. That repeated cancellation produced periodic blank pages
    // every few pages while the reader was still measuring its sizes. The worker now
    // snapshots the latest layout at each iteration and keeps its progress.
    LaunchedEffect(renderer, safeBounds, anchorReady) {
        val current = renderer ?: return@LaunchedEffect
        if (safeBounds.width <= 0f || safeBounds.height <= 0f) return@LaunchedEffect
        if (cacheWidthPx != safeBounds.width) {
            baseCache.values.forEach { runCatching { it.recycle() } }
            baseCache.clear()
            previewCache.values.forEach { runCatching { it.recycle() } }
            previewCache.clear()
            detailTile?.bitmap?.let { runCatching { it.recycle() } }
            detailTile = null
            cacheWidthPx = safeBounds.width
            baseTick++
        }
        if (!anchorReady) return@LaunchedEffect
        val prefetchExtra = PdfContinuousGeometry.PREFETCH_EXTRA_PAGES
        while (currentCoroutineContext().isActive) {
            val layoutNow = latestLayout.value
            if (layoutNow.pageCount == 0) {
                delay(PREFETCH_IDLE_DELAY_MS)
                continue
            }
            val zoomNow = zoom
            val scrollNow = scroll
            val movingNow = userInteracting || motionJob.value?.isActive == true
            val visibleNow = PdfContinuousGeometry.visiblePages(
                layoutNow, zoomNow, scrollNow, safeBounds,
            )
            // Each candidate is strictly in a state that has no bitmap for the target
            // stage yet. After a render the page is added to that cache, so the next
            // iteration cannot choose it for the same stage again. This is the progress
            // guarantee that the v51 loop violated (it re-selected visible pages whose
            // quick preview already existed while still marking them "unrendered").
            // Candidate order is visible-first and, inside the visible range, prefers the
            // edge the content is entering from. The previous unordered "first visible"
            // scan rendered the leaving edge first while scrolling forward, so pages still
            // entering the viewport waited behind ones already scrolled past.
            val thumbnailCandidate = PdfContinuousGeometry.prefetchCandidates(
                layout = layoutNow,
                zoom = zoomNow,
                scroll = scrollNow,
                bounds = safeBounds,
                cached = baseCache.keys + previewCache.keys,
                extraPages = prefetchExtra,
                direction = scrollingDirection,
            ).firstOrNull()
            val fullCandidate = PdfContinuousGeometry.prefetchCandidates(
                layout = layoutNow,
                zoom = zoomNow,
                scroll = scrollNow,
                bounds = safeBounds,
                cached = baseCache.keys,
                extraPages = prefetchExtra,
                direction = scrollingDirection,
            ).firstOrNull()
            val visibleNeedsThumb = thumbnailCandidate?.takeIf { it in visibleNow }
            val visibleNeedsFull = fullCandidate?.takeIf { it in visibleNow }
            val choice: Pair<Int, Boolean>? = when {
                visibleNeedsThumb != null -> visibleNeedsThumb to false
                // While the finger or fling is moving, keep the single worker on cheap
                // thumbnails. A long full-page render at that moment left every page
                // entering the viewport blank until it finished. Full pages are filled
                // right after the motion settles.
                movingNow -> thumbnailCandidate?.let { it to false }
                visibleNeedsFull != null -> visibleNeedsFull to true
                fullCandidate != null -> fullCandidate to true
                else -> null
            }
            if (choice == null) {
                if (movingNow) {
                    delay(PREFETCH_IDLE_DELAY_MS)
                    continue
                }
                // Every page in the window has a full bitmap. Wait for the visible range
                // (or a layout/zoom change) rather than spinning on the current state.
                snapshotFlow {
                    val window = PdfContinuousGeometry.visiblePages(
                        layoutNow, zoom, scroll, safeBounds, extraPages = prefetchExtra,
                    )
                    if (window.any { it !in baseCache }) window else null
                }.filterNotNull().first()
                continue
            }
            val (index, targetFull) = choice
            val storedSize = pageSizes.getOrNull(index)?.takeIf {
                it.width > 0f && it.height > 0f
            }
            val size = storedSize ?: withContext(Dispatchers.IO) {
                runCatching { current.pageSize(index) }.getOrNull()
            }
            if (size == null || size.width <= 0f || size.height <= 0f) {
                failed = true
                delay(500)
                continue
            }
            if (storedSize == null) {
                val updatedSizes = pageSizes.copyOf()
                if (index in updatedSizes.indices) {
                    updatedSizes[index] = size
                    pageSizes = updatedSizes
                    // Defer the aspect/layout update to the idle watcher; changing page
                    // heights in the middle of a gesture shifted the visible pages.
                    pendingMeasuredSizes[index] = size
                }
                continue
            }
            val renderScale = if (targetFull) BASE_RENDER_SCALE else QUICK_RENDER_SCALE
            val pageWidth = (safeBounds.width * renderScale).roundToInt().coerceAtLeast(1)
            val pageHeight = (size.height / size.width * pageWidth).roundToInt().coerceAtLeast(1)
            val bitmap = renderRegionSafely(
                renderer = current,
                pageIndex = index,
                region = RectF(0f, 0f, size.width, size.height),
                outWidth = pageWidth,
                outHeight = pageHeight,
            )
            if (bitmap == null) {
                failed = true
                delay(500)
                continue
            }
            if (bitmap.isRecycled) continue
            failed = false
            if (targetFull) {
                baseCache.remove(index)?.let { runCatching { it.recycle() } }
                baseCache[index] = bitmap
                // Keep the low-resolution copy of this page. Full-page bitmaps are
                // evicted as the reader moves on; the thumbnail is the replay buffer
                // for scrolling back. Pages that were full-prefetched before ever
                // being visible have no thumbnail yet, so make one from the full
                // bitmap (1/4 width, cheap) before the full page can be evicted.
                if (index !in previewCache) {
                    val thumbWidth = (safeBounds.width * QUICK_RENDER_SCALE)
                        .roundToInt().coerceAtLeast(1)
                    val thumbHeight = (size.height / size.width * thumbWidth)
                        .roundToInt().coerceAtLeast(1)
                    runCatching {
                        Bitmap.createScaledBitmap(bitmap, thumbWidth, thumbHeight, true)
                    }.getOrNull()
                        ?.takeIf { it !== bitmap && !it.isRecycled }
                        ?.let { previewCache[index] = it }
                }
                val visibleAfter = PdfContinuousGeometry.visiblePages(
                    layoutNow, zoom, scroll, safeBounds,
                )
                val focus = PdfContinuousGeometry.currentPage(
                    layoutNow, zoom, scroll, safeBounds,
                ) ?: visibleAfter.firstOrNull() ?: index
                val halo = (visibleAfter.first - CACHE_KEEP_RADIUS)..
                    (visibleAfter.last + CACHE_KEEP_RADIUS)
                // Never evict the just-rendered page in the same iteration: that would
                // make the next loop choose it again and defeat the progress guarantee.
                val protectedPages = halo.expandToInclude(index)
                trimBaseCache(
                    cache = baseCache,
                    visible = protectedPages,
                    focus = focus,
                    budgetBytes = baseCacheBudgetBytes,
                )
            } else {
                previewCache.remove(index)?.let { runCatching { it.recycle() } }
                previewCache[index] = bitmap
            }
            if (previewCache.size > MAX_PREVIEW_CACHED_PAGES) {
                // Read the CURRENT layout/scroll after the render. The earlier snapshot
                // was taken before a possibly slow render; if the user had scrolled in
                // the meantime it protected pages that were already gone and recycled a
                // thumbnail that had just entered the viewport, causing a blank flash.
                val evictLayout = latestLayout.value
                val evictVisible = PdfContinuousGeometry.visiblePages(
                    evictLayout, zoom, scroll, safeBounds,
                )
                val evictFocus = PdfContinuousGeometry.currentPage(
                    evictLayout, zoom, scroll, safeBounds,
                ) ?: index
                val protectedRange = evictVisible.takeIf { !it.isEmpty() }?.let {
                    (it.first - CACHE_KEEP_RADIUS).coerceAtLeast(0)..
                        (it.last + CACHE_KEEP_RADIUS).coerceAtMost(evictLayout.pageCount - 1)
                } ?: IntRange.EMPTY
                val victim = previewCache.keys
                    .filter { it !in protectedRange && it != index }
                    .sortedByDescending { kotlin.math.abs(it - evictFocus) }
                    .firstOrNull()
                if (victim != null) {
                    previewCache.remove(victim)?.let { runCatching { it.recycle() } }
                }
            }
            baseTick++
        }
    }

    // High-resolution detail tile for the visible part of the centered page. Keyed by
    // renderTick (gesture end) rather than zoom/scroll, so it never competes with gestures.
    LaunchedEffect(renderer, layout, safeBounds, renderTick) {
        val current = renderer ?: return@LaunchedEffect
        if (zoom <= PdfContinuousGeometry.MIN_ZOOM + 0.01f ||
            layout.pageCount == 0 || safeBounds.width <= 0f
        ) {
            detailTile?.bitmap?.let { runCatching { it.recycle() } }
            detailTile = null
            return@LaunchedEffect
        }
        val center = PdfContinuousGeometry.centerPage(layout, zoom, scroll, safeBounds)
            ?: return@LaunchedEffect
        val pageRect = PdfContinuousGeometry.pageScreenRect(center, layout, zoom, scroll, safeBounds)
        val left = maxOf(pageRect.left, safeBounds.left)
        val top = maxOf(pageRect.top, safeBounds.top)
        val right = minOf(pageRect.right, safeBounds.right)
        val bottom = minOf(pageRect.bottom, safeBounds.bottom)
        if (right <= left || bottom <= top) return@LaunchedEffect
        val region = Rect(
            ((left - pageRect.left) / pageRect.width).coerceIn(0f, 1f),
            ((top - pageRect.top) / pageRect.height).coerceIn(0f, 1f),
            ((right - pageRect.left) / pageRect.width).coerceIn(0f, 1f),
            ((bottom - pageRect.top) / pageRect.height).coerceIn(0f, 1f),
        )
        val size = pageSizes.getOrNull(center) ?: return@LaunchedEffect
        if (size.width <= 0f || size.height <= 0f) return@LaunchedEffect
        val fullPageWidthPx = pageRect.width * DETAIL_RENDER_SCALE
        val fullPageHeightPx = pageRect.height * DETAIL_RENDER_SCALE
        val outWidth = (fullPageWidthPx * region.width).roundToInt().coerceAtLeast(1)
        val outHeight = (fullPageHeightPx * region.height).roundToInt().coerceAtLeast(1)
        val bitmap = renderRegionSafely(
            renderer = current,
            pageIndex = center,
            region = RectF(
                region.left * size.width,
                region.top * size.height,
                region.right * size.width,
                region.bottom * size.height,
            ),
            outWidth = outWidth,
            outHeight = outHeight,
        ) ?: return@LaunchedEffect
        detailTile?.bitmap?.let { runCatching { it.recycle() } }
        detailTile = ContinuousPdfTile(bitmap, center, region, safeBounds.width)
    }

    // 观察"阅读线下的当前页"必须在副作用里做，绝不能写成
    // `val currentPage by derivedStateOf { ... }` + `LaunchedEffect(currentPage)`：
    // 后者把 currentPage 当作组合 key 读取，页面交界每经过一次阅读线（0.25 高度）
    // 就会让整个画布重组一次，恰好落在滚动帧里，就是"交界处卡一下"。
    // snapshotFlow 在组合外观察，只把真正的页变化交给这个 effect，不触发重组。
    LaunchedEffect(layout, safeBounds) {
        snapshotFlow { PdfContinuousGeometry.currentPage(layout, zoom, scroll, safeBounds) }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { page ->
                if (!hasHostPage || !anchorReady || page == lastReportedCenter) return@collect
                // Coalesce fast fling page crossings into the page where the viewport settles;
                // a changed page cancels this collect body and starts the poll for the new page.
                delay(120)
                lastReportedCenter = page
                val nowMs = android.os.SystemClock.uptimeMillis()
                recentlyReported[page] = nowMs
                if (recentlyReported.size > 64) {
                    val cutoff = nowMs - HOST_ANCHOR_SETTLE_MS * 4
                    val iterator = recentlyReported.entries.iterator()
                    while (iterator.hasNext()) {
                        if (iterator.next().value < cutoff) iterator.remove()
                    }
                    while (recentlyReported.size > 64) {
                        val oldest = recentlyReported.minByOrNull { it.value }?.key ?: break
                        recentlyReported.remove(oldest)
                    }
                }
                latestOnPageChanged(page)
            }
    }

    // Test panel controls both decay family and its friction. Rebuild the spec when
    // those values change; each gesture reads the current `decay` value.
    val tuningDecayMode = FlingTuning.decayMode
    val tuningFriction = FlingTuning.frictionMultiplier
    val tuningThreshold = FlingTuning.absVelocityThreshold
    val exponentialSpec = remember(tuningFriction, tuningThreshold) {
        exponentialDecay<Float>(
            frictionMultiplier = tuningFriction,
            absVelocityThreshold = tuningThreshold,
        )
    }
    val splineSpec = rememberSplineBasedDecay<Float>()
    val decay = if (tuningDecayMode == FlingTuning.DECAY_EXPONENTIAL) {
        exponentialSpec
    } else splineSpec
    // 手势协程常驻，衰减曲线变化后要实时读取最新 spec 才能立即生效。
    val latestDecay by rememberUpdatedState(decay)
    var pendingTap by remember { mutableStateOf<Pair<Offset, Long>?>(null) }
    var lastTapAt by remember { mutableStateOf(0L) }

    LaunchedEffect(pendingTap) {
        val tap = pendingTap ?: return@LaunchedEffect
        delay(DOUBLE_TAP_INTERVAL_MS)
        if (pendingTap == tap) {
            pendingTap = null
            val action = latestTapActionGrid.actionAt(tap.first.x, tap.first.y, viewport.width, viewport.height)
            when (action) {
                ReaderTapAction.NEXT_PAGE -> turnPageInCanvas(ReaderTurnDirection.NEXT)
                ReaderTapAction.PREVIOUS_PAGE -> turnPageInCanvas(ReaderTurnDirection.PREVIOUS)
                else -> latestOnTapAction(action)
            }
        }
    }

    val surfaceDescription = stringResource(R.string.pdf_zoom_hint)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clipToBounds()
            .onSizeChanged { viewport = Size(it.width.toFloat(), it.height.toFloat()) }
            .semantics { contentDescription = surfaceDescription }
            .pointerInput(book.bookUrl) {
                awaitEachGesture {
                    // wait for the next real press; awaitFirstDown returns at the end of the
                    // previous gesture, so stopping the fling here would kill inertia at lift.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // The button is a sibling overlay inside this Box, so ignore a press on
                    // its circle and let clickable handle it; otherwise the page-level
                    // handler can fire a tap turn/menu at the same time. Use the full
                    // surface size (not safeBounds) because the lock button is anchored to
                    // the same screen edge as the annotation FAB, outside content padding.
                    val buttonSizePx = latestLockButtonSizePx.value
                    val buttonEndPx = latestLockButtonEndPx.value
                    val buttonBottomPx = latestLockButtonBottomPx.value
                    val surfaceSize = latestViewport.value
                    val buttonRight = surfaceSize.width - buttonEndPx
                    val buttonLeft = buttonRight - buttonSizePx
                    val buttonBottom = surfaceSize.height - buttonBottomPx
                    val buttonTop = buttonBottom - buttonSizePx
                    if (down.position.x in buttonLeft..buttonRight &&
                        down.position.y in buttonTop..buttonBottom
                    ) {
                        latestOnInteraction()
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                        }
                        return@awaitEachGesture
                    }
                    motionJob.value?.cancel()
                    userInteracting = true
                    // A finger down overrides any host page waiting to be applied.
                    pendingHostAnchor = null
                    latestOnInteraction()
                    pendingTap = null
                    val nowAtDown = System.currentTimeMillis()
                    val doubleTapCandidate = nowAtDown - lastTapAt <= DOUBLE_TAP_INTERVAL_MS
                    if (doubleTapCandidate) lastTapAt = 0L
                    val tracker = VelocityTracker().also { it.addPosition(down.uptimeMillis, down.position) }
                    var totalDrag = 0f
                    var dragOffset = Offset.Zero
                    var moved = false
                    var multiTouch = false
                    var longPressed = false
                    var active = true
                    var edgeBrightnessActive = false
                    var edgeBrightnessStartValue = 0
                    var edgeBrightnessValue = 0
                    var edgeBrightnessCancelled = false
                    val edgeBrightnessCandidate = latestEdgeBrightnessEnabled.value &&
                        ReaderEdgeBrightness.isOnEdge(
                            down.position.x, surfaceSize.width, edgeBrightnessWidthPx,
                        )
                    var edgeBrightnessPending = edgeBrightnessCandidate
                    val longPressJob = animationScope.launch {
                        delay(LONG_PRESS_TIMEOUT_MS)
                        if (!moved && !longPressed) {
                            longPressed = true
                            val target = PdfContinuousGeometry.pageAtScreenPoint(
                                down.position, latestGestureLayout.value,
                                zoom, scroll, latestGestureBounds.value,
                            )
                            if (target != null) latestOnLongPress(target, down.position)
                        }
                    }
                    try {
                        while (active) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            val allUp = event.changes.none { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid()
                            if (edgeBrightnessActive && event.changes.size > 1) {
                                // A second finger cancels the brightness swipe; it must never leak
                                // into PDF pinch/pan or leave the brightness preview uncommitted.
                                edgeBrightnessActive = false
                                edgeBrightnessCancelled = true
                                latestBrightnessCancel.value(edgeBrightnessStartValue)
                                edgeBrightnessHud.value = null
                            }
                            if (edgeBrightnessCancelled) {
                                if (allUp) {
                                    active = false
                                    userInteracting = false
                                }
                                continue
                            }
                            if (longPressed) {
                                if (allUp) active = false
                                continue
                            }
                            if (event.changes.size > 1) {
                                multiTouch = true
                                longPressJob.cancel()
                            }
                            val delta = change.positionChange()
                            // Always track the gesture displacement; the pending/recognition
                            // checks below and fallback to normal pan both rely on it.
                            dragOffset += delta
                            if (edgeBrightnessPending && !edgeBrightnessActive &&
                                !longPressed && !multiTouch && event.changes.size == 1 &&
                                ReaderEdgeBrightness.isVerticalSwipe(
                                    dragOffset.x,
                                    dragOffset.y,
                                    edgeBrightnessSlopPx,
                                )
                            ) {
                                edgeBrightnessActive = true
                                edgeBrightnessPending = false
                                edgeBrightnessStartValue = latestBrightnessStart.value()
                                    .coerceIn(ReaderEdgeBrightness.MIN_BRIGHTNESS, ReaderEdgeBrightness.MAX_BRIGHTNESS)
                                edgeBrightnessValue = edgeBrightnessStartValue
                                longPressJob.cancel()
                                moved = true
                                motionJob.value?.cancel()
                                latestBrightnessPreview.value(edgeBrightnessValue)
                                edgeBrightnessHud.value = edgeBrightnessValue
                                change.consume()
                                continue
                            }
                            // While waiting to see whether this edge press is a vertical
                            // brightness swipe, do not let the same delta pan the PDF first.
                            if (edgeBrightnessPending && !edgeBrightnessActive &&
                                !longPressed && !multiTouch && event.changes.size == 1
                            ) {
                                if (allUp) {
                                    // A plain tap on the edge must still reach the tap action:
                                    // fall through to the regular end-of-gesture handling.
                                    edgeBrightnessPending = false
                                } else if (kotlin.math.abs(dragOffset.x) > kotlin.math.abs(dragOffset.y) &&
                                    kotlin.math.abs(dragOffset.x) >= edgeBrightnessSlopPx
                                ) {
                                    // Clearly horizontal: hand the held movement back to normal
                                    // PDF panning once so the edge does not swallow it.
                                    edgeBrightnessPending = false
                                    moved = true
                                    longPressJob.cancel()
                                    scroll = PdfContinuousGeometry.clampScroll(
                                        scroll - if (horizontalPanLocked) {
                                            Offset(0f, dragOffset.y)
                                        } else dragOffset,
                                        latestGestureLayout.value,
                                        zoom,
                                        latestGestureBounds.value,
                                    )
                                    change.consume()
                                    continue
                                } else {
                                    change.consume()
                                    continue
                                }
                            }
                            if (edgeBrightnessActive) {
                                edgeBrightnessValue = ReaderEdgeBrightness.valueForDrag(
                                    edgeBrightnessStartValue,
                                    down.position.y,
                                    change.position.y,
                                    latestViewport.value.height,
                                )
                                latestBrightnessPreview.value(edgeBrightnessValue)
                                edgeBrightnessHud.value = edgeBrightnessValue
                                change.consume()
                                if (allUp) {
                                    active = false
                                    userInteracting = false
                                    latestBrightnessCommit.value(edgeBrightnessValue)
                                }
                                continue
                            }
                            if (event.changes.size > 1 || zoomChange != 1f) {
                                if (zoomChange != 1f) multiTouch = true
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    moved = true
                                    longPressJob.cancel()
                                    val changed = PdfContinuousGeometry.transformGesture(
                                        layout = latestGestureLayout.value,
                                        bounds = latestGestureBounds.value,
                                        zoom = zoom,
                                        scroll = scroll,
                                        zoomChange = zoomChange,
                                        panChange = panChange,
                                        centroid = centroid,
                                    )
                                    zoom = changed.first
                                    scroll = if (horizontalPanLocked) {
                                        // Two-finger zoom must not smuggle the page sideways;
                                        // keep the current horizontal offset and let only the
                                        // vertical anchor follow the pinch.
                                        PdfContinuousGeometry.clampScroll(
                                            changed.second.copy(x = scroll.x),
                                            latestGestureLayout.value,
                                            changed.first,
                                            latestGestureBounds.value,
                                        )
                                    } else changed.second
                                }
                            } else {
                                totalDrag += delta.getDistance()
                                if (totalDrag > TAP_SLOP_PX) {
                                    moved = true
                                    longPressJob.cancel()
                                    if (delta.y != 0f) {
                                        scrollingDirection = if (delta.y < 0f) 1 else -1
                                    }
                                    scroll = PdfContinuousGeometry.clampScroll(
                                        scroll - if (horizontalPanLocked) {
                                            Offset(0f, delta.y)
                                        } else delta,
                                        latestGestureLayout.value,
                                        zoom, latestGestureBounds.value,
                                    )
                                }
                                tracker.addPosition(change.uptimeMillis, change.position)
                            }
                            if (allUp) {
                                active = false
                                userInteracting = false
                                if (!longPressed && !moved && !multiTouch && totalDrag <= TAP_SLOP_PX) {
                                    if (doubleTapCandidate) {
                                        lastTapAt = 0L
                                        pendingTap = null
                                        val targetZoom = if (zoom > 1.05f) {
                                            1f
                                        } else {
                                            PdfContinuousGeometry.DOUBLE_TAP_ZOOM
                                        }
                                        val changed = PdfContinuousGeometry.zoomTo(
                                            layout = latestGestureLayout.value,
                                            bounds = latestGestureBounds.value,
                                            zoom = zoom,
                                            scroll = scroll,
                                            targetZoom = targetZoom,
                                            anchorScreen = down.position,
                                        )
                                        zoom = changed.first
                                        scroll = if (horizontalPanLocked) {
                                            PdfContinuousGeometry.clampScroll(
                                                changed.second.copy(x = scroll.x),
                                                latestGestureLayout.value,
                                                changed.first,
                                                latestGestureBounds.value,
                                            )
                                        } else changed.second
                                        renderTick++
                                    } else {
                                        lastTapAt = System.currentTimeMillis()
                                        pendingTap = down.position to lastTapAt
                                    }
                                    renderTick++
                                } else if (!longPressed) {
                                    lastTapAt = 0L
                                    if (moved && !multiTouch) {
                                        val vector = tracker.calculateVelocity().let {
                                            Offset(it.x, it.y)
                                        }
                                        val rawSpeed = vector.getDistance()
                                        val speed = FlingTuning.tunedSpeed(rawSpeed)
                                        val unit = if (rawSpeed > 0f) vector / rawSpeed else Offset.Zero
                                        // A purely sideways flick while locked must not even start
                                        // vertical motion; a diagonal flick keeps only its y part.
                                        if (speed > 0f && (!horizontalPanLocked || unit.y != 0f)) {
                                            motionJob.value = animationScope.launch {
                                                try {
                                                    var lastValue = 0f
                                                    Animatable(0f).animateDecay(speed, latestDecay) {
                                                        val travelled = value - lastValue
                                                        lastValue = value
                                                        if (unit.y != 0f) {
                                                            scrollingDirection = if (unit.y < 0f) 1 else -1
                                                        }
                                                        scroll = PdfContinuousGeometry.clampScroll(
                                                            scroll - if (horizontalPanLocked) {
                                                                Offset(0f, unit.y * travelled)
                                                            } else unit * travelled,
                                                            latestGestureLayout.value,
                                                            zoom, latestGestureBounds.value,
                                                        )
                                                    }
                                                } finally {
                                                    renderTick++
                                                }
                                            }
                                        }
                                    }
                                    renderTick++
                                }
                            }
                        }
                    } finally {
                        longPressJob.cancel()
                        userInteracting = false
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Read the cache-version counter inside the draw lambda so cache updates
            // invalidate the canvas without re-running drawing while gestures are moving.
            baseTick
            if (layout.pageCount == 0) return@Canvas
            val visible = PdfContinuousGeometry.visiblePages(
                layout, zoom, scroll, safeBounds, extraPages = 1,
            )
            if (!visible.isEmpty() && cacheWidthPx == safeBounds.width) {
                for (index in visible) {
                    val bitmap = baseCache[index] ?: previewCache[index]
                    val dst = PdfContinuousGeometry.pageScreenRect(
                        index, layout, zoom, scroll, safeBounds,
                    )
                    if (bitmap != null && !bitmap.isRecycled) {
                        drawImage(
                            image = bitmap.asImageBitmap(),
                            dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
                            dstSize = IntSize(
                                dst.width.roundToInt().coerceAtLeast(1),
                                dst.height.roundToInt().coerceAtLeast(1),
                            ),
                            filterQuality = if (index in baseCache) {
                                FilterQuality.Medium
                            } else FilterQuality.Low,
                        )
                    } else {
                        // Fill the known page rectangle so a fast fling does not make
                        // incoming pages look like gaps while their first preview renders.
                        drawRect(
                            color = Color(0xFFF2F2F2),
                            topLeft = Offset(dst.left, dst.top),
                            size = Size(dst.width, dst.height),
                        )
                    }
                }
            }
            val tile = detailTile
            if (tile != null && !tile.bitmap.isRecycled &&
                tile.widthPx == safeBounds.width
            ) {
                val pageRect = PdfContinuousGeometry.pageScreenRect(
                    tile.pageIndex, layout, zoom, scroll, safeBounds,
                )
                val dst = Rect(
                    pageRect.left + pageRect.width * tile.region.left,
                    pageRect.top + pageRect.height * tile.region.top,
                    pageRect.left + pageRect.width * tile.region.right,
                    pageRect.top + pageRect.height * tile.region.bottom,
                )
                drawImage(
                    image = tile.bitmap.asImageBitmap(),
                    dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
                    dstSize = IntSize(
                        dst.width.roundToInt().coerceAtLeast(1),
                        dst.height.roundToInt().coerceAtLeast(1),
                    ),
                    filterQuality = FilterQuality.High,
                )
            }
        }
        // baseTick makes cache additions observable to composition for the first-frame
        // overlay; after a page is cached the canvas itself paints it in the draw phase.
        baseTick
        if (failed && baseCache.isEmpty() && previewCache.isEmpty() && detailTile == null) {
            AppText(
                text = stringResource(R.string.pdf_zoom_failed),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (!failed && baseCache.isEmpty() && previewCache.isEmpty() && detailTile == null) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
        ReaderEdgeBrightnessHud(
            value = edgeBrightnessHud,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 96.dp),
        )
        // PDF-only floating control, centered above the annotation FAB. It is a
        // sibling of the gesture Canvas, so taps on it never become page drags/turns.
        // It follows the FAB upward when the annotation panel opens (the panel is
        // drawn above this surface and must not cover the lock button). The state is
        // saveable per book, so rotation keeps the chosen lock.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = HorizontalLockButtonEnd,
                    bottom = lockButtonBottomDp,
                )
                .size(HorizontalLockButtonSize)
                .background(
                    // Match the annotation FAB's translucent look instead of a solid dark disk.
                    color = Color(0x99222222),
                    shape = CircleShape,
                )
                .border(
                    width = if (horizontalPanLocked) 1.5.dp else 0.5.dp,
                    color = if (horizontalPanLocked) Color(0xFFFFC857) else Color(0x66FFFFFF),
                    shape = CircleShape,
                )
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (horizontalPanLocked) "允许左右滑动" else "锁定左右滑动",
                ) {
                    horizontalPanLocked = !horizontalPanLocked
                }
                .semantics {
                    contentDescription = if (horizontalPanLocked) "允许左右滑动" else "锁定左右滑动"
                },
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (horizontalPanLocked) {
                        Icons.Filled.Lock
                    } else {
                        Icons.Filled.SwapHoriz
                    },
                    contentDescription = null,
                    tint = if (horizontalPanLocked) {
                        Color(0xE6FFC857)
                    } else {
                        Color(0xE6FFFFFF)
                    },
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

private fun IntRange.expandToInclude(value: Int): IntRange =
    minOf(first, value)..maxOf(last, value)

/**
 * Recycle pages farthest from the current reading focus when the base bitmap cache grows
 * past its byte budget. Currently visible pages are protected so the screen never loses
 * a page that is on screen merely to make room for a distant prefetch.
 */
private fun trimBaseCache(
    cache: MutableMap<Int, Bitmap>,
    visible: IntRange,
    focus: Int,
    budgetBytes: Long,
) {
    var totalBytes = cache.values.sumOf { bitmap ->
        if (bitmap.isRecycled) 0L else bitmap.allocationByteCount.toLong()
    }
    if (totalBytes <= budgetBytes) return
    val victims = cache.keys
        .filter { it !in visible }
        .sortedByDescending { kotlin.math.abs(it - focus) }
    for (key in victims) {
        if (totalBytes <= budgetBytes) break
        val bitmap = cache.remove(key) ?: continue
        totalBytes -= if (bitmap.isRecycled) 0L else bitmap.allocationByteCount.toLong()
        runCatching { bitmap.recycle() }
    }
}

/**
 * Runs a blocking region render on IO while always delivering the resulting bitmap even if
 * the caller was cancelled mid-render. A cancelled allocation is recycled before returning.
 */
private suspend fun renderRegionSafely(
    renderer: PdfPageRenderer,
    pageIndex: Int,
    region: RectF,
    outWidth: Int,
    outHeight: Int,
): Bitmap? {
    val rendered = withContext(NonCancellable + Dispatchers.IO) {
        runCatching { renderer.renderRegion(pageIndex, region, outWidth, outHeight) }.getOrNull()
    }
    if (!currentCoroutineContext().isActive) {
        rendered?.let { runCatching { it.recycle() } }
        return null
    }
    return rendered
}
