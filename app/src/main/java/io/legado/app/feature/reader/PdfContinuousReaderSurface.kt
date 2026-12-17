package io.legado.app.feature.reader

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.feature.reader.core.gesture.ReaderTapAction
import io.legado.app.feature.reader.core.gesture.ReaderTapActionGrid
import io.legado.app.feature.reader.core.model.PdfContinuousGeometry
import io.legado.app.feature.reader.core.transition.ReaderAutoPagePolicy
import io.legado.app.model.localBook.PdfPageRenderer
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val LONG_PRESS_TIMEOUT_MS = 600L
private const val TAP_SLOP_PX = 12f
private const val DOUBLE_TAP_INTERVAL_MS = 320L
private const val BASE_RENDER_SCALE = 1f
private const val DETAIL_RENDER_SCALE = 1.25f
private const val MAX_CACHED_BASE_PAGES = 6

private data class ContinuousPdfTile(
    val bitmap: Bitmap,
    val pageIndex: Int,
    val region: Rect,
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
    autoReadSpeedSeconds: Int = 60,
    onAutoPageStop: () -> Unit = {},
    canAutoPageTurn: () -> Boolean = { true },
    onPageChanged: (Int) -> Unit = {},
    onLongPress: (pageIndex: Int, offset: Offset) -> Unit = { _, _ -> },
    onTapAction: (ReaderTapAction) -> Unit = {},
    onInteraction: () -> Unit = {},
) {
    var viewport by remember { mutableStateOf(Size.Zero) }
    var renderer by remember(book.bookUrl) { mutableStateOf<PdfPageRenderer?>(null) }
    var failed by remember(book.bookUrl) { mutableStateOf(false) }
    var pageCount by remember(book.bookUrl) { mutableIntStateOf(0) }
    var aspects by remember(book.bookUrl) { mutableStateOf(FloatArray(0)) }
    var pageSizes by remember(book.bookUrl) { mutableStateOf<Array<PdfPageRenderer.SizeF?>>(emptyArray()) }
    var renderTick by remember(book.bookUrl) { mutableIntStateOf(0) }
    var baseTick by remember(book.bookUrl) { mutableIntStateOf(0) }

    val latestTapActionGrid by rememberUpdatedState(tapActionGrid)
    val latestOnTapAction by rememberUpdatedState(onTapAction)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnInteraction by rememberUpdatedState(onInteraction)
    val latestOnPageChanged by rememberUpdatedState(onPageChanged)
    val latestAutoPageStop by rememberUpdatedState(onAutoPageStop)
    val latestCanAutoPageTurn by rememberUpdatedState(canAutoPageTurn)

    // Owned by the composition (main thread). Bitmaps are only added/removed on main; IO
    // returns a finished bitmap and cancellation recycles it instead of mutating the cache.
    val baseCache = remember(book.bookUrl) { mutableMapOf<Int, Bitmap>() }
    var detailTile by remember(book.bookUrl) { mutableStateOf<ContinuousPdfTile?>(null) }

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
        val measuredSizes = arrayOfNulls<PdfPageRenderer.SizeF>(count)
        // Measure every page once: page sizes are needed for layout under uniform width.
        // They are small value objects, so keeping one array per open PDF is acceptable;
        // bitmaps, by contrast, stay bounded in the small page cache below.
        val measured = withContext(Dispatchers.IO) {
            FloatArray(count) { index ->
                val size = runCatching { current.pageSize(index) }.getOrNull()
                measuredSizes[index] = size
                if (size == null || size.width <= 0f) {
                    PdfContinuousGeometry.DEFAULT_PAGE_ASPECT
                } else {
                    size.height / size.width
                }
            }
        }
        pageSizes = measuredSizes
        aspects = measured
    }

    DisposableEffect(book.bookUrl) {
        onDispose {
            baseCache.values.forEach { runCatching { it.recycle() } }
            baseCache.clear()
            detailTile?.bitmap?.let { runCatching { it.recycle() } }
            detailTile = null
        }
    }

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
    val layout = remember(aspects, safeBounds.width) {
        PdfContinuousGeometry.layout(aspects, safeBounds.width)
    }

    var zoom by remember(book.bookUrl) { mutableFloatStateOf(1f) }
    var scroll by remember(book.bookUrl) { mutableStateOf(Offset.Zero) }
    var externalAnchor by remember(book.bookUrl) { mutableStateOf<Int?>(pageIndex.takeIf { it >= 0 }) }
    var lastReportedCenter by remember(book.bookUrl) { mutableIntStateOf(-1) }
    var hasHostPage by remember(book.bookUrl) { mutableStateOf(pageIndex >= 0) }
    var anchorReady by remember(book.bookUrl) { mutableStateOf(false) }

    // The host position is a one-shot target: center that page top after layout is ready.
    // Our own onPageChanged callbacks update lastReportedCenter first, so they do not re-anchor.
    LaunchedEffect(layout.pageCount, externalAnchor) {
        val target = externalAnchor ?: return@LaunchedEffect
        if (layout.pageCount <= 0) return@LaunchedEffect
        val safeTarget = target.coerceIn(0, layout.pageCount - 1)
        lastReportedCenter = safeTarget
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
    LaunchedEffect(pageIndex) {
        if (pageIndex < 0) return@LaunchedEffect
        hasHostPage = true
        if (layout.pageCount <= 0) return@LaunchedEffect
        val target = pageIndex.coerceIn(0, layout.pageCount - 1)
        if (target != lastReportedCenter) {
            externalAnchor = target
        } else if (externalAnchor == null) {
            anchorReady = true
        }
    }

    val visibleWindow by remember(layout, safeBounds) {
        derivedStateOf {
            PdfContinuousGeometry.visiblePages(layout, zoom, scroll, safeBounds, extraPages = 1)
        }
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
            latestOnTapAction(ReaderTapAction.NEXT_PAGE)
        }
    }

    // Base page bitmaps for the nearby window. Render one page per effect launch so the
    // first finished page appears immediately; baseTick then starts the next missing page.
    // The effect is keyed by the integer page range, not per-frame scroll, so dragging
    // never waits for native rendering.
    LaunchedEffect(renderer, layout, visibleWindow, baseTick, anchorReady) {
        val current = renderer ?: return@LaunchedEffect
        if (!anchorReady || visibleWindow.isEmpty() ||
            safeBounds.width <= 0f || safeBounds.height <= 0f
        ) {
            return@LaunchedEffect
        }
        val index = visibleWindow.firstOrNull { it !in baseCache } ?: return@LaunchedEffect
        val size = pageSizes.getOrNull(index) ?: return@LaunchedEffect
        if (size.width <= 0f || size.height <= 0f) return@LaunchedEffect
        val pageWidth = (safeBounds.width * BASE_RENDER_SCALE).roundToInt().coerceAtLeast(1)
        val pageHeight = (size.height / size.width * pageWidth).roundToInt().coerceAtLeast(1)
        val bitmap = renderRegionSafely(
            renderer = current,
            pageIndex = index,
            region = RectF(0f, 0f, size.width, size.height),
            outWidth = pageWidth,
            outHeight = pageHeight,
        ) ?: return@LaunchedEffect
        if (index !in baseCache) baseCache[index] = bitmap else bitmap.recycle()
        while (baseCache.size > MAX_CACHED_BASE_PAGES) {
            val victim = baseCache.keys.firstOrNull { it !in visibleWindow }
                ?: baseCache.keys.firstOrNull()
                ?: break
            baseCache.remove(victim)?.let { runCatching { it.recycle() } }
        }
        baseTick++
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
        detailTile = ContinuousPdfTile(bitmap, center, region)
    }

    // derivedStateOf keeps scroll/zoom changes out of composition: only a visible page
    // change recomposes and notifies the host, so dragging stays entirely in draw/input.
    val currentPage by remember(layout, safeBounds) {
        derivedStateOf { PdfContinuousGeometry.currentPage(layout, zoom, scroll, safeBounds) }
    }
    LaunchedEffect(currentPage) {
        val page = currentPage ?: return@LaunchedEffect
        if (!hasHostPage || !anchorReady || page == lastReportedCenter) return@LaunchedEffect
        // Coalesce fast fling page crossings into the page where the viewport settles;
        // a changed center cancels this effect and starts the poll for the new page.
        delay(120)
        lastReportedCenter = page
        latestOnPageChanged(page)
    }

    val decay = rememberSplineBasedDecay<Float>()
    val animationScope = rememberCoroutineScope()
    var pendingTap by remember { mutableStateOf<Pair<Offset, Long>?>(null) }
    var lastTapAt by remember { mutableStateOf(0L) }
    var flingJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    LaunchedEffect(pendingTap) {
        val tap = pendingTap ?: return@LaunchedEffect
        delay(DOUBLE_TAP_INTERVAL_MS)
        if (pendingTap == tap) {
            pendingTap = null
            latestOnTapAction(
                latestTapActionGrid.actionAt(tap.first.x, tap.first.y, viewport.width, viewport.height)
            )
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
            .pointerInput(book.bookUrl, layout, safeBounds) {
                awaitEachGesture {
                    // wait for the next real press; awaitFirstDown returns at the end of the
                    // previous gesture, so stopping the fling here would kill inertia at lift.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    flingJob?.cancel()
                    latestOnInteraction()
                    pendingTap = null
                    val nowAtDown = System.currentTimeMillis()
                    val doubleTapCandidate = nowAtDown - lastTapAt <= DOUBLE_TAP_INTERVAL_MS
                    if (doubleTapCandidate) lastTapAt = 0L
                    val tracker = VelocityTracker().also { it.addPosition(down.uptimeMillis, down.position) }
                    var totalDrag = 0f
                    var moved = false
                    var multiTouch = false
                    var longPressed = false
                    var active = true
                    val longPressJob = animationScope.launch {
                        delay(LONG_PRESS_TIMEOUT_MS)
                        if (!moved && !longPressed) {
                            longPressed = true
                            val target = PdfContinuousGeometry.pageAtScreenPoint(
                                down.position, layout, zoom, scroll, safeBounds,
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
                            if (longPressed) {
                                if (allUp) active = false
                                continue
                            }
                            if (event.changes.size > 1) {
                                multiTouch = true
                                longPressJob.cancel()
                            }
                            if (event.changes.size > 1 || zoomChange != 1f) {
                                if (zoomChange != 1f) multiTouch = true
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    moved = true
                                    longPressJob.cancel()
                                    val changed = PdfContinuousGeometry.transformGesture(
                                        layout = layout,
                                        bounds = safeBounds,
                                        zoom = zoom,
                                        scroll = scroll,
                                        zoomChange = zoomChange,
                                        panChange = panChange,
                                        centroid = centroid,
                                    )
                                    zoom = changed.first
                                    scroll = changed.second
                                }
                            } else {
                                val delta = change.positionChange()
                                totalDrag += delta.getDistance()
                                if (totalDrag > TAP_SLOP_PX) {
                                    moved = true
                                    longPressJob.cancel()
                                    scroll = PdfContinuousGeometry.clampScroll(
                                        scroll - delta, layout, zoom, safeBounds,
                                    )
                                }
                                tracker.addPosition(change.uptimeMillis, change.position)
                            }
                            if (allUp) {
                                active = false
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
                                            layout = layout,
                                            bounds = safeBounds,
                                            zoom = zoom,
                                            scroll = scroll,
                                            targetZoom = targetZoom,
                                            anchorScreen = down.position,
                                        )
                                        zoom = changed.first
                                        scroll = changed.second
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
                                        val speed = vector.getDistance()
                                        if (speed > 1f) {
                                            val unit = vector / speed
                                            flingJob = animationScope.launch {
                                                try {
                                                    var lastValue = 0f
                                                    Animatable(0f).animateDecay(speed, decay) {
                                                        val travelled = value - lastValue
                                                        lastValue = value
                                                        scroll = PdfContinuousGeometry.clampScroll(
                                                            scroll - unit * travelled,
                                                            layout, zoom, safeBounds,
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
            if (!visible.isEmpty()) {
                for (index in visible) {
                    val bitmap = baseCache[index] ?: continue
                    if (bitmap.isRecycled) continue
                    val dst = PdfContinuousGeometry.pageScreenRect(
                        index, layout, zoom, scroll, safeBounds,
                    )
                    drawImage(
                        image = bitmap.asImageBitmap(),
                        dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
                        dstSize = IntSize(
                            dst.width.roundToInt().coerceAtLeast(1),
                            dst.height.roundToInt().coerceAtLeast(1),
                        ),
                        filterQuality = FilterQuality.Medium,
                    )
                }
            }
            val tile = detailTile
            if (tile != null && !tile.bitmap.isRecycled) {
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
        if (failed && baseCache.isEmpty() && detailTile == null) {
            AppText(
                text = stringResource(R.string.pdf_zoom_failed),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (!failed && baseCache.isEmpty() && detailTile == null) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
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
