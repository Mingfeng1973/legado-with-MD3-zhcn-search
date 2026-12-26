package io.legado.app.ui.book.read.sheet

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    // 刚扫描完整书时 imageIndex 会从 0 跳到当前图片的真实下标；重建 AnimatedContent
    // 以该下标为起点，不要播一次“同一张图从左滑到右”的假切图动画。
    var galleryVersion by remember(src, show) { mutableIntStateOf(0) }
    val latestImageIndex by rememberUpdatedState(imageIndex)
    val latestImages by rememberUpdatedState(images)

    LaunchedEffect(show, src, book?.bookUrl) {
        if (!show || book == null) return@LaunchedEffect
        images = listOf(src)
        imageIndex = 0
        galleryReady = false
        val allImages = try {
            BookHelp.collectBookImages(book)
        } catch (_: Exception) {
            emptyList()
        }
        val current = allImages.indexOf(src)
        if (current >= 0) {
            val moved = current != imageIndex
            images = allImages
            imageIndex = current
            galleryReady = true
            if (moved) galleryVersion++
        }
    }

    // 当前图片加载后，后台把相邻图片也准备好；本地书解包、网络书下载都走阅读器同一条缓存链。
    LaunchedEffect(imageIndex, galleryReady) {
        if (!galleryReady) return@LaunchedEffect
        val currentBook = book ?: return@LaunchedEffect
        val bookSource = ReadBook.bookSource
        for (offset in listOf(-1, 1)) {
            val neighbor = images.getOrNull(imageIndex + offset) ?: continue
            try {
                ImageProvider.cacheImage(currentBook, neighbor, bookSource)
            } catch (_: Exception) {
                // 邻居预热失败不影响当前图片，滑到它时再按需加载。
            }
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

    fun loadRemoteImage(view: PhotoView, imageSrc: String) {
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
        request
            .placeholder(R.drawable.ic_image)
            .error(R.drawable.image_loading_error)
            .dontTransform()
            .downsample(DownsampleStrategy.NONE)
            .into(view)
    }

    fun loadImage(view: PhotoView, imageSrc: String) {
        val bitmap = ImageProvider.get(imageSrc)
        if (bitmap != null) {
            view.setImageBitmap(bitmap)
            return
        }
        val currentBook = ReadBook.book
        val file = currentBook?.let { BookHelp.getImage(it, imageSrc) }
        if (file?.exists() == true) {
            ImageLoader.load(view.context, file)
                .placeholder(R.drawable.ic_image)
                .error(R.drawable.image_loading_error)
                .dontTransform()
                .downsample(DownsampleStrategy.NONE)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .into(view)
            return
        }
        if (currentBook == null) {
            loadRemoteImage(view, imageSrc)
            return
        }
        // 未读章节的图片还没下载/解包：沿用阅读器 ImageProvider 的缓存链按需准备，
        // 不能直接显示默认错误图，否则整书图库翻到后面全是占位图。
        view.setImageResource(R.drawable.ic_image)
        val bookSource = ReadBook.bookSource
        scope.launch {
            val cached = try {
                ImageProvider.cacheImage(currentBook, imageSrc, bookSource)
            } catch (_: Exception) {
                null
            }
            if (view.tag != imageSrc) return@launch
            if (cached != null && cached.exists()) {
                ImageLoader.load(view.context, cached)
                    .error(R.drawable.image_loading_error)
                    .dontTransform()
                    .downsample(DownsampleStrategy.NONE)
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .into(view)
            } else {
                loadRemoteImage(view, imageSrc)
            }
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
        title = null,
        // 禁用抽屉的上下拖拽手势，避免与 PhotoView 的双指缩放/单指平移抢触摸事件
        sheetGesturesEnabled = false,
        showDragHandle = false,
        showSheetBorder = false,
        contentPaddingEnabled = false,
        fullWindow = true,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Box(Modifier.fillMaxSize()) {
        key(galleryVersion) {
            AnimatedContent(
                targetState = imageIndex,
                transitionSpec = {
                    val forward = targetState > initialState
                        (slideInHorizontally(tween(180)) { width ->
                            if (forward) width else -width
                        } togetherWith slideOutHorizontally(tween(180)) { width ->
                        if (forward) -width else width
                    })
                },
                label = "photo-gallery",
                modifier = Modifier.fillMaxSize(),
            ) { targetIndex ->
                val targetSrc = images.getOrNull(targetIndex) ?: src
                AndroidView(
                    factory = { ctx ->
                        PhotoView(ctx).apply {
                            setMaxScale(8f)
                            clampScaleToRange = true
                            verticalSwipeZoomWhenFit = true
                            tag = targetSrc
                            loadImage(this, targetSrc)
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
                                val nextIndex = latestImageIndex + direction
                                if (nextIndex in latestImages.indices) {
                                    imageIndex = nextIndex
                                }
                            }
                        } else {
                            null
                        }
                        if (view.tag != targetSrc) {
                            view.tag = targetSrc
                            loadImage(view, targetSrc)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (galleryReady && images.size > 1) {
            Text(
                text = sheetTitle,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp)
                    .background(
                        Color.Black.copy(alpha = 0.45f),
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        }
    }
}
