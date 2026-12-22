package io.legado.app.ui.book.read.sheet

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.help.book.BookHelp
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.model.BookCover
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.image.PhotoView
import io.legado.app.utils.ImageSaveUtils.saveImageToGallery
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

@Composable
fun PhotoSheet(
    show: Boolean,
    src: String,
    sourceOrigin: String? = null,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val book = ReadBook.book
    var images by remember(src, show) { mutableStateOf(listOf(src)) }
    var imageIndex by remember(src, show) { mutableIntStateOf(0) }
    var galleryReady by remember(src, show) { mutableStateOf(false) }

    LaunchedEffect(show, src, book?.bookUrl) {
        if (!show || book == null) return@LaunchedEffect
        val allImages = try {
            BookHelp.collectBookImages(book)
        } catch (_: Exception) {
            emptyList()
        }
        val current = allImages.indexOf(src)
        if (current >= 0) {
            images = allImages
            imageIndex = current
            galleryReady = true
        }
    }

    // JPEG 压缩与 MediaStore 写入都不能留在主线程（Bitmap.compress 是 @WorkerThread）；
    // toastOnUi 内部会切回主线程提示。
    val saveImage: (Bitmap) -> Unit = { bitmap ->
        scope.launch(Dispatchers.IO) {
            val byteArray = ByteArrayOutputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, stream)
                stream.toByteArray()
            }
            val success = saveImageToGallery(context, byteArray)
            context.toastOnUi(
                if (success) resources.getString(R.string.save_success)
                else resources.getString(R.string.save_failed)
            )
        }
    }

    fun loadImage(view: PhotoView, imageSrc: String) {
        val bitmap = ImageProvider.get(imageSrc)
        if (bitmap != null) {
            view.setImageBitmap(bitmap)
            return
        }
        val file = ReadBook.book?.let { book -> BookHelp.getImage(book, imageSrc) }
        if (file?.exists() == true) {
            ImageLoader.load(view.context, file)
                .placeholder(BookCover.defaultDrawable)
                .error(R.drawable.image_loading_error)
                .dontTransform()
                .downsample(DownsampleStrategy.NONE)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .into(view)
        } else {
            val request = ImageLoader.load(view.context, imageSrc).apply {
                sourceOrigin?.let { origin ->
                    apply(
                        RequestOptions().set(
                            OkHttpModelLoader.sourceOriginOption,
                            origin
                        )
                    )
                }
            }
            request.placeholder(BookCover.defaultDrawable)
                .error(BookCover.defaultDrawable)
                .dontTransform()
                .downsample(DownsampleStrategy.NONE)
                .into(view)
        }
    }

    val baseTitle = stringResource(R.string.photo)
    val sheetTitle = if (galleryReady && images.size > 1) {
        "$baseTitle ${imageIndex + 1}/${images.size}"
    } else {
        baseTitle
    }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = sheetTitle,
        // 禁用抽屉的上下拖拽手势，避免与 PhotoView 的双指缩放/单指平移抢触摸事件
        sheetGesturesEnabled = false,
        showDragHandle = false,
        showSheetBorder = false,
    ) {
        AndroidView(
            factory = { ctx ->
                PhotoView(ctx).apply {
                    setMaxScale(8f)
                    clampScaleToRange = true
                    tag = src
                    loadImage(this, src)
                    // Long press to save
                    setOnLongClickListener {
                        (drawable as? BitmapDrawable)?.bitmap?.let(saveImage)
                        true
                    }
                }
            },
            update = { view ->
                view.onHorizontalSwipe = if (galleryReady && images.size > 1) {
                    { direction ->
                        val nextIndex = imageIndex + direction
                        if (nextIndex in images.indices) {
                            imageIndex = nextIndex
                        }
                    }
                } else {
                    null
                }
                val targetSrc = images.getOrNull(imageIndex) ?: src
                if (view.tag != targetSrc) {
                    view.tag = targetSrc
                    loadImage(view, targetSrc)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 8.dp),
        )
    }
}
