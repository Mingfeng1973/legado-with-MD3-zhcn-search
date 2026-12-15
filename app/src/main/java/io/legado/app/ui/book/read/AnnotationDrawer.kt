package io.legado.app.ui.book.read

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.model.ReadBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.dialog.ColorPickerSheet
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 同一本书的“注释对照”面板：屏幕右侧的小圆按钮切换，底部半屏以内显示任意章节纯文本。
 * 面板内有调色按钮，可即时改按钮色与面板色（本次阅读会话有效）。
 */
@Composable
fun AnnotationDrawer(
    onLoadChapter: suspend (Int) -> Pair<String, String>,
    readFabColor: () -> Int,
    readPanelColor: () -> Int,
    onSaveColor: (Boolean, Int) -> Unit,
    readFontSize: () -> Int,
    readFontWeight: () -> Int,
    onSaveFontSize: (Int) -> Unit,
    onSaveFontWeight: (Int) -> Unit,
    mainChapterIndex: Int,
) {
    val isNight = ReadStyleResolver.isNightTheme()
    // 从持久化设置读色（未设置时回退菜单配色）；切换日/夜主题时重新读取
    var fabColorInt by remember { mutableIntStateOf(readFabColor()) }
    var panelColorInt by remember { mutableIntStateOf(readPanelColor()) }
    var fontSize by remember { mutableIntStateOf(readFontSize()) }
    var fontWeight by remember { mutableIntStateOf(readFontWeight()) }
    LaunchedEffect(isNight) {
        fabColorInt = readFabColor()
        panelColorInt = readPanelColor()
        fontSize = readFontSize()
        fontWeight = readFontWeight()
    }
    var showPicker by remember { mutableStateOf(false) }
    var pickingFab by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }

    var showPanel by remember { mutableStateOf(false) }
    var panelHeight by remember { mutableFloatStateOf(300f) }
    Box(Modifier.fillMaxSize()) {
        if (showPanel) {
            AnnotationPanel(
                fabColorInt = fabColorInt,
                panelColorInt = panelColorInt,
                fontSize = fontSize,
                fontWeight = fontWeight,
                panelHeight = panelHeight,
                onHeightChange = { panelHeight = it.coerceIn(180f, 600f) },
                onOpenSettings = { showSettings = true },
                onFontSizeChange = { newSize ->
                    fontSize = newSize.coerceIn(9, 24)
                    onSaveFontSize(fontSize)
                },
                onLoadChapter = onLoadChapter,
                mainChapterIndex = mainChapterIndex,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        AnnotationFab(
            expanded = showPanel,
            colorInt = fabColorInt,
            onClick = { showPanel = !showPanel },
            expandedOffset = panelHeight,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }

    ColorPickerSheet(
        show = showPicker,
        initialColor = if (pickingFab) fabColorInt else panelColorInt,
        onDismissRequest = { showPicker = false },
        onColorSelected = { color ->
            if (pickingFab) {
                fabColorInt = color
                onSaveColor(true, color)
            } else {
                panelColorInt = color
                onSaveColor(false, color)
            }
            showPicker = false
        },
    )

    if (showSettings) {
        AppModalBottomSheet(
            show = true,
            onDismissRequest = { showSettings = false },
            title = stringResource(R.string.annotation_settings_title),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
                // 颜色：每项独占一行
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.annotation_fab_color), modifier = Modifier.weight(1f), color = LegadoTheme.colorScheme.onSurface)
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(fabColorInt)).border(1.dp, LegadoTheme.colorScheme.outline, CircleShape).clickable {
                        pickingFab = true; showPicker = true
                    })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.annotation_panel_color), modifier = Modifier.weight(1f), color = LegadoTheme.colorScheme.onSurface)
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(panelColorInt)).border(1.dp, LegadoTheme.colorScheme.outline, CircleShape).clickable {
                        pickingFab = false; showPicker = true
                    })
                }
                Spacer(Modifier.height(16.dp))
                // 字号
                Text(stringResource(R.string.annotation_font_size, fontSize), color = LegadoTheme.colorScheme.onSurface)
                Slider(
                    value = fontSize.toFloat(),
                    onValueChange = { fontSize = it.roundToInt().coerceIn(9, 24) },
                    onValueChangeFinished = { onSaveFontSize(fontSize) },
                    valueRange = 9f..24f,
                )
                Spacer(Modifier.height(16.dp))
                // 字重：0跟随主窗 1正常 2粗 3细，四个平分宽度
                Text(stringResource(R.string.annotation_font_weight), color = LegadoTheme.colorScheme.onSurface)
                val weights = listOf(
                    0 to R.string.annotation_weight_follow,
                    1 to R.string.annotation_weight_normal,
                    2 to R.string.annotation_weight_bold,
                    3 to R.string.annotation_weight_light,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    weights.forEach { (value, labelRes) ->
                        androidx.compose.material3.FilterChip(
                            modifier = Modifier.weight(1f),
                            selected = fontWeight == value,
                            onClick = { fontWeight = value; onSaveFontWeight(value) },
                            label = { Text(stringResource(labelRes), style = LegadoTheme.typography.labelSmall) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                // 字体：跟随主窗，字体名做 URL 解码并截断，避免一长串编码
                val rawFont = io.legado.app.help.config.ReadBookConfig.textFont
                val decodedFont = try {
                    java.net.URLDecoder.decode(rawFont, "UTF-8")
                } catch (e: Exception) { rawFont }
                val fontName = decodedFont.takeIf { it.isNotBlank() }
                    ?.let { java.io.File(it).name }
                    ?.let { if (it.length > 24) it.take(24) + "…" else it }
                    ?: stringResource(R.string.annotation_font_follow_system)
                Text(
                    stringResource(R.string.annotation_font_follow, fontName),
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AnnotationFab(
    expanded: Boolean,
    colorInt: Int,
    onClick: () -> Unit,
    expandedOffset: Float = 300f,
    modifier: Modifier = Modifier,
) {
    val fabColor = Color(colorInt)
    val fabContent = if (fabColor.luminance() > 0.5f) Color.Black else Color.White
    val fabBorder = if (fabColor.luminance() > 0.5f) Color.Black.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.8f)
    val bottomDp = if (expanded) (expandedOffset + 20).dp else 44.dp
    Box(
        modifier = modifier
            .padding(end = 12.dp, bottom = bottomDp)
            .size(32.dp)
            .clip(CircleShape)
            .background(fabColor)
            .border(1.5.dp, fabBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.annotation_fab_label),
            style = LegadoTheme.typography.labelSmall,
            color = fabContent,
        )
    }
}

@Composable
private fun AnnotationPanel(
    fabColorInt: Int,
    panelColorInt: Int,
    fontSize: Int,
    fontWeight: Int,
    panelHeight: Float,
    onHeightChange: (Float) -> Unit,
    onOpenSettings: () -> Unit,
    onFontSizeChange: (Int) -> Unit,
    onLoadChapter: suspend (Int) -> Pair<String, String>,
    mainChapterIndex: Int,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val chapterCount = ReadBook.chapterSize.coerceAtLeast(0)
    var chapterIndex by remember { mutableIntStateOf(ReadBook.durChapterIndex.coerceAtLeast(0)) }
    // 滑块用独立的浮点状态，避免拖动时被 roundToInt 拽回原位导致拖不动
    var sliderValue by remember { mutableFloatStateOf(ReadBook.durChapterIndex.coerceAtLeast(0).toFloat()) }
    var content by remember { mutableStateOf("") }
    var chapterTitle by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()
    // 按章节记住滚动位置：切走时保存，切回时恢复
    val scrollPositions = remember { mutableMapOf<Int, Int>() }
    var searchQuery by remember { mutableStateOf("") }

    fun load(index: Int) {
        // 切章前记住当前章的滚动位置
        scrollPositions[chapterIndex] = scrollState.value
        chapterIndex = index
        if (chapterCount <= 0) {
            content = ""
            loading = false
            return
        }
        val generation = ++loadGeneration
        loading = true
        scope.launch {
            val (title, text) = onLoadChapter(index)
            // 只让最新一次请求生效，避免并发时旧章节覆盖新章节
            if (generation == loadGeneration) {
                chapterTitle = title
                content = text
                // 恢复本章上次的滚动位置（没有则从头）
                scrollState.scrollTo(scrollPositions[index] ?: 0)
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { load(chapterIndex) }

    // 主窗口翻章时，小窗延迟跟随：等用户真停在新章再切，避免滑过头又滑回导致来回跳
    LaunchedEffect(mainChapterIndex) {
        delay(500)
        // LaunchedEffect 在新值到来时会取消旧协程，能走到这里说明用户已停在这一章 500ms
        if (mainChapterIndex != chapterIndex) {
            chapterIndex = mainChapterIndex
            sliderValue = mainChapterIndex.toFloat()
            load(mainChapterIndex)
        }
    }

    val panelColor = Color(panelColorInt)
    val panelContent = if (panelColor.luminance() > 0.5f) Color.Black else Color.White
    // 正文左右距屏幕边各 9dp
    val sidePadding = 9.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(panelHeight.dp)
            .background(panelColor)
            .padding(horizontal = sidePadding),
    ) {
        // 顶部拖动把手：上下拖动调整面板高度
        val dragDensity = androidx.compose.ui.platform.LocalDensity.current.density
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        // dragAmount 是 px，panelHeight 是 dp，按密度换算后更顺滑
                        onHeightChange(panelHeight - dragAmount / dragDensity)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(width = 40.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(panelContent.copy(alpha = 0.4f))
            )
        }
        if (ReadBook.book == null || chapterCount <= 0) {
            Text(
                text = stringResource(R.string.annotation_no_book),
                modifier = Modifier.fillMaxWidth().height(120.dp).padding(16.dp),
                style = LegadoTheme.typography.bodyMedium,
                color = panelContent,
            )
        } else {
            // 章节标题居中显示
            if (chapterTitle.isNotBlank()) {
                Text(
                    text = chapterTitle,
                    style = LegadoTheme.typography.titleSmall,
                    color = panelContent,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                )
            }
            // 直接用 legado 提取的原文（自带段落缩进与分隔），不再改写换行
            // 去掉正文里残留的 <img src="..."> 标签文本（注释窗只显示文字，不显示图片）
            val normalized = content.replace(Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE), "[图片]")
            // 正文开头常重复章节标题，已单独居中显示，这里去掉避免重复
            val body = when {
                loading -> stringResource(R.string.annotation_loading)
                content.isBlank() -> stringResource(R.string.annotation_empty)
                else -> if (chapterTitle.isNotBlank() && normalized.trimStart().startsWith(chapterTitle)) {
                    // 只去掉重复的标题文字，保留其后的段首缩进（　　）
                    normalized.trimStart().removePrefix(chapterTitle)
                } else normalized
            }
            // 窗内搜索：输入关键词定位到正文对应位置
            TextField(
                value = searchQuery,
                onValueChange = { q ->
                    searchQuery = q
                    if (q.isNotBlank()) {
                        val idx = body.indexOf(q, ignoreCase = true)
                        if (idx >= 0) {
                            val ratio = idx.toFloat() / body.length.coerceAtLeast(1)
                            scope.launch {
                                kotlinx.coroutines.delay(100)
                                val max = scrollState.maxValue
                                if (max > 0) scrollState.animateScrollTo((max * ratio).toInt())
                                else {
                                    // maxValue 还没算出来时重试几次
                                    repeat(5) {
                                        kotlinx.coroutines.delay(100)
                                        val m = scrollState.maxValue
                                        if (m > 0) { scrollState.animateScrollTo((m * ratio).toInt()); return@repeat }
                                    }
                                }
                            }
                        }
                    }
                },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.annotation_search_hint), style = LegadoTheme.typography.labelSmall) },
                textStyle = LegadoTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(bottom = 2.dp),
            )
            // 字体跟随主窗；字重变化时重新加载 Typeface
            val bodyTypeface = androidx.compose.runtime.remember(fontWeight) {
                val cfg = io.legado.app.help.config.ReadBookConfig
                val weight = when (fontWeight) {
                    1 -> 400; 2 -> 700; 3 -> 300
                    else -> cfg.textBold
                }
                io.legado.app.feature.reader.platform.ReaderAndroidPaintFactory.loadTypeface(
                    cfg.textFont, weight, false,
                    when (cfg.systemTypefaces) { 1 -> "serif"; 2 -> "monospace"; else -> "sans-serif" }
                )
            }
            val density = androidx.compose.ui.platform.LocalDensity.current
            val bodySize = fontSize.toFloat() * density.fontScale * density.density
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(bottom = 8.dp),
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        io.legado.app.ui.widget.image.JustifiedTextView(ctx).apply {
                            setContent(body, panelContent.toArgb(), bodySize, bodyTypeface)
                        }
                    },
                    update = { view -> view.setContent(body, panelContent.toArgb(), bodySize, bodyTypeface) },
                )
            }
            // 章节滑块 + 调色按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = {
                    if (chapterIndex > 0) {
                        chapterIndex -= 1
                        sliderValue = chapterIndex.toFloat()
                        load(chapterIndex)
                    }
                }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = null, tint = panelContent)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Slider(
                        value = sliderValue.coerceIn(0f, (chapterCount - 1).toFloat()),
                        onValueChange = { sliderValue = it },
                        onValueChangeFinished = {
                            chapterIndex = sliderValue.roundToInt().coerceIn(0, chapterCount - 1)
                            sliderValue = chapterIndex.toFloat()
                            load(chapterIndex)
                        },
                        valueRange = 0f..(chapterCount - 1).toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(fabColorInt),
                            activeTrackColor = Color(fabColorInt),
                            inactiveTrackColor = panelContent.copy(alpha = 0.25f),
                            inactiveTickColor = panelContent.copy(alpha = 0.25f),
                            activeTickColor = Color(fabColorInt),
                        ),
                    )
                    Text(
                        text = stringResource(R.string.annotation_chapter_progress, chapterIndex + 1, chapterCount),
                        style = LegadoTheme.typography.labelMedium,
                        color = panelContent,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                IconButton(onClick = {
                    if (chapterIndex < chapterCount - 1) {
                        chapterIndex += 1
                        sliderValue = chapterIndex.toFloat()
                        load(chapterIndex)
                    }
                }) {
                    Icon(Icons.Default.ArrowForward, contentDescription = null, tint = panelContent)
                }
                // 设置按钮：颜色、字号、字重、字体都在这里
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = panelContent)
                }
            }
        }
    }
}
