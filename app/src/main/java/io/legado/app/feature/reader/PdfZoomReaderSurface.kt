package io.legado.app.feature.reader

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import io.legado.app.feature.reader.core.model.PdfZoomGeometry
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
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DOUBLE_TAP_INTERVAL_MS = 320L
private const val TAP_SLOP_PX = 12f
private const val LONG_PRESS_TIMEOUT_MS = 600L
private const val SWIPE_PAGE_THRESHOLD_PX = 80f

private data class PdfTile(
    val bitmap: android.graphics.Bitmap,
    /** Normalized page rectangle covered by [bitmap]. */
    val pageRegion: Rect,
)

/**
 * PDF 专用阅读表面：页面由 [PdfPageRenderer] 按当前可见区域重新渲染为高分辨率位图。
 * 双指缩放、单指拖动平移、双击切换放大/适应。翻页、目录、进度与菜单仍由阅读宿主控制。
 *
 * @param contentPaddingLeft 等系统栏/刘海避让像素，页面适配与缩放的显示范围都落在安全区内。
 * @param autoPageActive 自动翻页开关；放大过程中只平移，未放大时按宿主翻页回调前进。
 * @param onLongPress 携带长按位置，便于复用现有的图片操作菜单。
 */
@Composable
fun PdfZoomReaderSurface(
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
    onTapAction: (ReaderTapAction) -> Unit = {},
    onLongPress: (Offset) -> Unit = {},
    onInteraction: () -> Unit = {},
) {
    var viewport by remember { mutableStateOf(Size.Zero) }
    var pageSize by remember(book.bookUrl, pageIndex) { mutableStateOf<PdfPageRenderer.SizeF?>(null) }
    var renderer by remember(book.bookUrl) { mutableStateOf<PdfPageRenderer?>(null) }
    var failed by remember(book.bookUrl, pageIndex) { mutableStateOf(false) }
    // Low/medium-resolution base of the whole page, shown while the detail tile is
    // rendering or while the user is zooming. The detail tile covers the visible region.
    var baseBitmap by remember(book.bookUrl, pageIndex) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var detailTile by remember(book.bookUrl, pageIndex) { mutableStateOf<PdfTile?>(null) }
    var renderTick by remember(book.bookUrl, pageIndex) { mutableIntStateOf(0) }

    val latestTapActionGrid by rememberUpdatedState(tapActionGrid)
    val latestOnTapAction by rememberUpdatedState(onTapAction)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOnInteraction by rememberUpdatedState(onInteraction)
    val latestAutoPageStop by rememberUpdatedState(onAutoPageStop)
    val latestCanAutoPageTurn by rememberUpdatedState(canAutoPageTurn)

    // Opening a PDF can touch disk/content providers; keep it off the UI thread.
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

    // The rendered tiles belong to the displayed page; recycle them when leaving it.
    DisposableEffect(book.bookUrl, pageIndex) {
        onDispose {
            baseBitmap?.recycle()
            baseBitmap = null
            detailTile?.bitmap?.recycle()
            detailTile = null
        }
    }

    LaunchedEffect(renderer, pageIndex) {
        val current = renderer ?: return@LaunchedEffect
        failed = false
        val size = withContext(Dispatchers.IO) {
            runCatching { current.pageSize(pageIndex) }.getOrNull()
        }
        if (pageSize != size) {
            baseBitmap?.recycle()
            baseBitmap = null
            detailTile?.bitmap?.recycle()
            detailTile = null
        }
        pageSize = size
        failed = size == null
    }

    val pdfSize = pageSize
    val safeBounds = remember(
        viewport,
        contentPaddingLeft,
        contentPaddingTop,
        contentPaddingRight,
        contentPaddingBottom,
    ) {
        PdfZoomGeometry.contentBounds(
            viewport,
            contentPaddingLeft,
            contentPaddingTop,
            contentPaddingRight,
            contentPaddingBottom,
        )
    }
    val fitRect = remember(pdfSize, safeBounds) {
        if (pdfSize == null) Rect.Zero
        else PdfZoomGeometry.fitRect(pdfSize.width, pdfSize.height, safeBounds)
    }
    var zoom by remember(book.bookUrl, pageIndex) { mutableFloatStateOf(PdfZoomGeometry.MIN_ZOOM) }
    var pan by remember(book.bookUrl, pageIndex) { mutableStateOf(Offset.Zero) }
    val displayRect = remember(fitRect, zoom, pan) {
        PdfZoomGeometry.transformRect(fitRect, zoom, pan)
    }
    LaunchedEffect(fitRect, safeBounds) {
        pan = PdfZoomGeometry.clampPan(fitRect, safeBounds, zoom, pan)
    }

    // Whole-page fallback rendered once per page/size. 2x the fitted extent keeps 1x
    // reading sharp and makes zoom-out gestures show the page instead of blank space.
    LaunchedEffect(renderer, pageIndex, pdfSize, safeBounds) {
        val current = renderer ?: return@LaunchedEffect
        if (pdfSize == null || safeBounds.width <= 0f || safeBounds.height <= 0f) {
            baseBitmap?.recycle()
            baseBitmap = null
            return@LaunchedEffect
        }
        val fit = PdfZoomGeometry.fitRect(pdfSize.width, pdfSize.height, safeBounds)
        if (fit.width <= 0f || fit.height <= 0f) return@LaunchedEffect
        val width = (fit.width * 2f).roundToInt().coerceAtLeast(1)
        val height = (fit.height * 2f).roundToInt().coerceAtLeast(1)
        val rendered = renderRegionSafely(
            renderer = current,
            pageIndex = pageIndex,
            region = android.graphics.RectF(0f, 0f, pdfSize.width, pdfSize.height),
            outWidth = width,
            outHeight = height,
        )
        if (rendered == null) {
            // The previous base still belongs to this page and remains valid; only clear it
            // when the book/page or geometry changed (handled by the dispose effect).
            return@LaunchedEffect
        }
        val old = baseBitmap
        baseBitmap = rendered
        if (old !== rendered) old?.recycle()
    }

    // The detail tile is rendered once a gesture ends or the page/viewport changes.
    // During drag and pinch only the existing tiles are transformed, so native rendering
    // never runs for every touch frame. Outside zoom the full-page base is sufficient.
    LaunchedEffect(renderer, pageIndex, pdfSize, safeBounds, renderTick) {
        val current = renderer ?: return@LaunchedEffect
        if (pdfSize == null || safeBounds.width <= 0f || safeBounds.height <= 0f) return@LaunchedEffect
        if (zoom <= PdfZoomGeometry.MIN_ZOOM + 0.0001f) {
            val old = detailTile?.bitmap
            detailTile = null
            if (old != null) old.recycle()
            return@LaunchedEffect
        }
        val shown = PdfZoomGeometry.transformRect(fitRect, zoom, pan)
        val region = PdfZoomGeometry.renderPageFraction(
            display = shown,
            viewport = safeBounds,
        ) ?: return@LaunchedEffect
        val pageWidthPx = (shown.width * (region.right - region.left) * 1.25f)
            .roundToInt().coerceAtLeast(1)
        val pageHeightPx = (shown.height * (region.bottom - region.top) * 1.25f)
            .roundToInt().coerceAtLeast(1)
        val rendered = renderRegionSafely(
            renderer = current,
            pageIndex = pageIndex,
            region = android.graphics.RectF(
                region.left * pdfSize.width,
                region.top * pdfSize.height,
                region.right * pdfSize.width,
                region.bottom * pdfSize.height,
            ),
            outWidth = pageWidthPx,
            outHeight = pageHeightPx,
        ) ?: return@LaunchedEffect
        val old = detailTile?.bitmap
        detailTile = PdfTile(rendered, region)
        if (old !== rendered) old?.recycle()
    }

    val gestureScope = rememberCoroutineScope()
    var pendingTap by remember { mutableStateOf<Pair<Offset, Long>?>(null) }
    var lastTapAt by remember { mutableStateOf(0L) }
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

    // Automatic page turns use the host's existing reader policy. While zoomed the page stays
    // still so the user can read the enlarged area; the menu can stop auto read at any time.
    val latestZoom by rememberUpdatedState(zoom)
    LaunchedEffect(autoPageActive, autoPagePaused, autoReadSpeedSeconds, pageIndex) {
        if (!autoPageActive || autoPagePaused) return@LaunchedEffect
        val duration = ReaderAutoPagePolicy.pageDurationMillis(autoReadSpeedSeconds)
        while (true) {
            delay(duration)
            if (latestZoom > PdfZoomGeometry.MIN_ZOOM + 0.0001f) continue
            if (!latestCanAutoPageTurn()) {
                latestAutoPageStop()
                break
            }
            latestOnTapAction(ReaderTapAction.NEXT_PAGE)
        }
    }

    val surfaceDescription = stringResource(R.string.pdf_zoom_hint)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clipToBounds()
            .onSizeChanged {
                viewport = Size(it.width.toFloat(), it.height.toFloat())
                renderTick++
            }
            .semantics { contentDescription = surfaceDescription }
            .pointerInput(book.bookUrl, pageIndex, pdfSize, safeBounds) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    latestOnInteraction()
                    // A new touch starts a fresh gesture: cancel any single-tap action still
                    // waiting for the double-tap window. Double tap is measured from the
                    // previous UP to this DOWN, as in the platform gesture detector.
                    pendingTap = null
                    val nowAtDown = System.currentTimeMillis()
                    val doubleTapCandidate = nowAtDown - lastTapAt <= DOUBLE_TAP_INTERVAL_MS
                    if (doubleTapCandidate) lastTapAt = 0L
                    var totalDrag = 0f
                    var totalX = 0f
                    var totalY = 0f
                    var moved = false
                    var multiTouch = false
                    var longPressed = false
                    // Long press keeps the existing photo action menu reachable on a PDF page.
                    val longPressJob = gestureScope.launch {
                        delay(LONG_PRESS_TIMEOUT_MS)
                        if (!moved && !longPressed) {
                            longPressed = true
                            latestOnLongPress(down.position)
                        }
                    }
                    try {
                        var active = true
                        while (active) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid()
                            val allUp = event.changes.none { it.pressed }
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
                                    val result = PdfZoomGeometry.zoomAround(
                                        fit = fitRect,
                                        bounds = safeBounds,
                                        zoom = zoom,
                                        pan = pan,
                                        zoomChange = zoomChange,
                                        panChange = panChange,
                                        centroid = centroid,
                                    )
                                    zoom = result.first
                                    pan = result.second
                                }
                            } else {
                                val delta = change.positionChange()
                                totalDrag += delta.getDistance()
                                totalX += delta.x
                                totalY += delta.y
                                if (totalDrag > TAP_SLOP_PX) {
                                    moved = true
                                    longPressJob.cancel()
                                    if (zoom > PdfZoomGeometry.MIN_ZOOM + 0.0001f) {
                                        pan = PdfZoomGeometry.clampPan(fitRect, safeBounds, zoom, pan + panChange)
                                    }
                                }
                            }
                            if (allUp) {
                                active = false
                                if (!longPressed && !multiTouch &&
                                    zoom <= PdfZoomGeometry.MIN_ZOOM + 0.0001f &&
                                    abs(totalX) >= SWIPE_PAGE_THRESHOLD_PX &&
                                    abs(totalX) > abs(totalY) * 1.2f
                                ) {
                                    latestOnTapAction(
                                        if (totalX < 0f) ReaderTapAction.NEXT_PAGE
                                        else ReaderTapAction.PREVIOUS_PAGE
                                    )
                                }
                                if (longPressed) {
                                    lastTapAt = 0L
                                } else if (!moved && !multiTouch && totalDrag <= TAP_SLOP_PX) {
                                    if (doubleTapCandidate) {
                                        lastTapAt = 0L
                                        pendingTap = null
                                        zoom = if (zoom > PdfZoomGeometry.MIN_ZOOM + 0.05f) {
                                            PdfZoomGeometry.MIN_ZOOM
                                        } else {
                                            PdfZoomGeometry.DOUBLE_TAP_ZOOM
                                        }
                                        pan = Offset.Zero
                                        renderTick++
                                    } else {
                                        lastTapAt = System.currentTimeMillis()
                                        pendingTap = down.position to lastTapAt
                                    }
                                } else {
                                    lastTapAt = 0L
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
            val base = baseBitmap
            if (base != null && !base.isRecycled) {
                drawImage(
                    image = base.asImageBitmap(),
                    dstOffset = IntOffset(displayRect.left.roundToInt(), displayRect.top.roundToInt()),
                    dstSize = IntSize(
                        displayRect.width.roundToInt().coerceAtLeast(1),
                        displayRect.height.roundToInt().coerceAtLeast(1),
                    ),
                    filterQuality = FilterQuality.High,
                )
            }
            val renderedTile = detailTile
            if (renderedTile != null && !renderedTile.bitmap.isRecycled) {
                val region = renderedTile.pageRegion
                // Map the detail region through the live display transform so pan and pinch
                // update every frame without invoking the native renderer.
                val dst = Rect(
                    displayRect.left + displayRect.width * region.left,
                    displayRect.top + displayRect.height * region.top,
                    displayRect.left + displayRect.width * region.right,
                    displayRect.top + displayRect.height * region.bottom,
                )
                drawImage(
                    image = renderedTile.bitmap.asImageBitmap(),
                    dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
                    dstSize = IntSize(
                        dst.width.roundToInt().coerceAtLeast(1),
                        dst.height.roundToInt().coerceAtLeast(1),
                    ),
                    filterQuality = FilterQuality.High,
                )
            }
        }
        if (failed && baseBitmap == null && detailTile == null) {
            AppText(
                text = stringResource(R.string.pdf_zoom_failed),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (baseBitmap == null && detailTile == null) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
    }
}

/**
 * Renders a PDF region while always receiving the resulting bitmap even if the caller was
 * cancelled mid-render. A cancellation during the blocking native render would otherwise lose
 * the allocated bitmap. The caller context is checked again before returning it.
 */
private suspend fun renderRegionSafely(
    renderer: PdfPageRenderer,
    pageIndex: Int,
    region: android.graphics.RectF,
    outWidth: Int,
    outHeight: Int,
): android.graphics.Bitmap? {
    val rendered = withContext(NonCancellable + Dispatchers.IO) {
        runCatching { renderer.renderRegion(pageIndex, region, outWidth, outHeight) }.getOrNull()
    }
    if (!currentCoroutineContext().isActive) {
        rendered?.recycle()
        return null
    }
    return rendered
}
