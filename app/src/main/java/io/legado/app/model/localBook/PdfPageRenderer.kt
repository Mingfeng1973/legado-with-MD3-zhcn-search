package io.legado.app.model.localBook

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import io.legado.app.data.entities.Book
import io.legado.app.help.book.getLocalUri
import io.legado.app.utils.isContentScheme
import splitties.init.appCtx
import java.io.Closeable
import java.io.File

/**
 * 独立的 PDF 高分辨率区域渲染器，供 PDF 缩放阅读界面按当前可见范围重绘。
 *
 * [PdfRenderer] 不是线程安全的，所有入口都串行化；调用方必须在 IO 线程使用 [renderRegion]。
 * 与 [PdfFile] 分开持有一份文档句柄，避免阅读界面的并发缩放影响封面/缓存生成。
 */
class PdfPageRenderer(book: Book) : Closeable {

    private val descriptor: ParcelFileDescriptor? = run {
        val uri = book.getLocalUri()
        runCatching {
            if (uri.isContentScheme()) appCtx.contentResolver.openFileDescriptor(uri, "r")
            else ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull()
    }
    private val renderer: PdfRenderer? = descriptor?.let { fd ->
        runCatching { PdfRenderer(fd) }.getOrNull()
    }

    val isReady: Boolean
        get() = renderer != null

    @Synchronized
    fun pageCount(): Int = renderer?.pageCount ?: 0

    /** 页面尺寸，单位为 PDF 点（1/72 英寸）。 */
    @Synchronized
    fun pageSize(pageIndex: Int): SizeF? {
        val renderer = renderer ?: return null
        if (pageIndex !in 0 until renderer.pageCount) return null
        return runCatching {
            renderer.openPage(pageIndex).use { page ->
                SizeF(page.width.toFloat(), page.height.toFloat())
            }
        }.getOrNull()
    }

    data class SizeF(val width: Float, val height: Float)

    /**
     * 将 [region] 指定的页面区域（PDF 点坐标）渲染到指定像素尺寸的位图。
     * 区域必须非空；输出尺寸会按上限裁剪以控制内存。
     */
    @Synchronized
    fun renderRegion(
        pageIndex: Int,
        region: RectF,
        outWidth: Int,
        outHeight: Int,
    ): Bitmap? {
        val renderer = renderer ?: return null
        if (pageIndex !in 0 until renderer.pageCount) return null
        if (region.width() <= 0f || region.height() <= 0f) return null
        val requestedWidth = outWidth.coerceIn(1, MAX_RENDER_EXTENT)
        val requestedHeight = outHeight.coerceIn(1, MAX_RENDER_EXTENT)
        // Keep the requested aspect ratio while capping the memory of a large tile.
        val scale = minOf(
            1f,
            MAX_RENDER_EXTENT.toFloat() / requestedWidth,
            MAX_RENDER_EXTENT.toFloat() / requestedHeight,
            kotlin.math.sqrt(MAX_RENDER_PIXELS.toFloat() / (requestedWidth.toLong() * requestedHeight)),
        )
        val width = (requestedWidth * scale).toInt().coerceAtLeast(1)
        val height = (requestedHeight * scale).toInt().coerceAtLeast(1)
        return runCatching {
            renderer.openPage(pageIndex).use { page ->
                val bitmap = createBitmap(width, height)
                bitmap.eraseColor(Color.WHITE)
                val scaleX = width / region.width()
                val scaleY = height / region.height()
                val matrix = Matrix().apply {
                    postScale(scaleX, scaleY)
                    postTranslate(-region.left * scaleX, -region.top * scaleY)
                }
                page.render(
                    bitmap,
                    Rect(0, 0, width, height),
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                )
                bitmap
            }
        }.getOrNull()
    }

    @Synchronized
    override fun close() {
        runCatching { renderer?.close() }
        runCatching { descriptor?.close() }
    }

    private companion object {
        /** 单张区域位图边长上限与像素上限：保证 32 位设备的内存安全。 */
        const val MAX_RENDER_EXTENT = 4096
        const val MAX_RENDER_PIXELS = 4_000_000
    }
}
