package io.legado.app.ui.book.read

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.legado.app.utils.ChineseUtils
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
    readTextColor: () -> Int,
    onSaveColor: (Boolean, Int) -> Unit,
    onSaveTextColor: (Int) -> Unit,
    readFontSize: () -> Int,
    readFontWeight: () -> Int,
    onSaveFontSize: (Int) -> Unit,
    onSaveFontWeight: (Int) -> Unit,
    mainChapterIndex: Int,
    showPanel: Boolean,
    onShowPanelChange: (Boolean) -> Unit,
) {
    val isNight = ReadStyleResolver.isNightTheme()
    // 从持久化设置读色（未设置时回退菜单配色）；切换日/夜主题时重新读取
    var fabColorInt by remember { mutableIntStateOf(readFabColor()) }
    var panelColorInt by remember { mutableIntStateOf(readPanelColor()) }
    var textColorInt by remember { mutableIntStateOf(readTextColor()) }
    var fontSize by remember { mutableIntStateOf(readFontSize()) }
    var fontWeight by remember { mutableIntStateOf(readFontWeight()) }
    LaunchedEffect(isNight) {
        fabColorInt = readFabColor()
        panelColorInt = readPanelColor()
        textColorInt = readTextColor()
        fontSize = readFontSize()
        fontWeight = readFontWeight()
    }
    var showPicker by remember { mutableStateOf(false) }
    // 0=按钮色 1=面板色 2=文字色
    var pickerTarget by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var searchBody by remember { mutableStateOf("") }
    var searchTarget by remember { mutableIntStateOf(-1) }

    Box(Modifier.fillMaxSize()) {
        if (showPanel) {
            AnnotationPanel(
                fabColorInt = fabColorInt,
                panelColorInt = panelColorInt,
                textColorInt = textColorInt,
                fontSize = fontSize,
                fontWeight = fontWeight,
                onOpenSettings = { showSettings = true },
                onOpenSearch = { text -> searchBody = text; showSearch = true },
                searchTarget = searchTarget,
                onSearchTargetConsumed = { searchTarget = -1 },
                onLoadChapter = onLoadChapter,
                mainChapterIndex = mainChapterIndex,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        AnnotationFab(
            expanded = showPanel,
            colorInt = fabColorInt,
            onClick = { onShowPanelChange(!showPanel) },
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }

    if (showSearch) {
        AnnotationSearchDialog(
            body = searchBody,
            onDismiss = { showSearch = false },
            onPick = { target -> showSearch = false; searchTarget = target },
        )
    }

    ColorPickerSheet(
        show = showPicker,
        initialColor = when (pickerTarget) {
            0 -> fabColorInt
            1 -> panelColorInt
            else -> effectiveTextColor(panelColorInt, textColorInt)
        },
        onDismissRequest = { showPicker = false },
        onColorSelected = { color ->
            when (pickerTarget) {
                0 -> {
                    fabColorInt = color
                    onSaveColor(true, color)
                }
                1 -> {
                    panelColorInt = color
                    onSaveColor(false, color)
                }
                else -> {
                    textColorInt = color
                    onSaveTextColor(color)
                }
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
                        pickerTarget = 0; showPicker = true
                    })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.annotation_panel_color), modifier = Modifier.weight(1f), color = LegadoTheme.colorScheme.onSurface)
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(panelColorInt)).border(1.dp, LegadoTheme.colorScheme.outline, CircleShape).clickable {
                        pickerTarget = 1; showPicker = true
                    })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.annotation_text_color), modifier = Modifier.weight(1f), color = LegadoTheme.colorScheme.onSurface)
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(effectiveTextColor(panelColorInt, textColorInt))).border(1.dp, LegadoTheme.colorScheme.outline, CircleShape).clickable {
                        pickerTarget = 2; showPicker = true
                    })
                }
                Spacer(Modifier.height(16.dp))
                // 字号
                Text(stringResource(R.string.annotation_font_size, fontSize), color = LegadoTheme.colorScheme.onSurface)
                Slider(
                    value = fontSize.toFloat(),
                    onValueChange = { fontSize = it.roundToInt().coerceIn(16, 30) },
                    onValueChangeFinished = { onSaveFontSize(fontSize) },
                    valueRange = 16f..30f,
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
    modifier: Modifier = Modifier,
) {
    val fabColor = Color(colorInt)
    val fabContent = if (fabColor.luminance() > 0.5f) Color.Black else Color.White
    val fabBorder = if (fabColor.luminance() > 0.5f) Color.Black.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.8f)
    Box(
        modifier = modifier
            .padding(end = 12.dp, bottom = if (expanded) 320.dp else 44.dp)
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

/** 注释文字颜色：已设置则用设置色，否则自动按面板深浅取黑/白 */
private fun effectiveTextColor(panelColorInt: Int, textColorInt: Int): Int =
    if (textColorInt != 0) textColorInt
    else if (Color(panelColorInt).luminance() > 0.5f) Color.Black.toArgb()
    else Color.White.toArgb()

@Composable
private fun AnnotationPanel(
    fabColorInt: Int,
    panelColorInt: Int,
    textColorInt: Int,
    fontSize: Int,
    fontWeight: Int,
    onOpenSettings: () -> Unit,
    onOpenSearch: (String) -> Unit,
    searchTarget: Int,
    onSearchTargetConsumed: () -> Unit,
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
    // 正文已按换行/分段缩进重新排版，搜索定位需要向该 View 查询"原文字符索引 → 行 y"。
    val bodyViewHolder = remember {
        arrayOfNulls<io.legado.app.ui.widget.image.JustifiedTextView>(1)
    }

    fun load(index: Int) {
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
                scrollState.animateScrollTo(0)
                loading = false
            }
        }
    }

    // 正文文本（去掉 img 标签、重复标题），供显示与搜索跳转共用
    val normalized = content.replace(Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE), "[图片]")
    val body = when {
        loading -> stringResource(R.string.annotation_loading)
        content.isBlank() -> stringResource(R.string.annotation_empty)
        else -> if (chapterTitle.isNotBlank() && normalized.trimStart().startsWith(chapterTitle)) {
            normalized.trimStart().removePrefix(chapterTitle)
        } else normalized
    }

    LaunchedEffect(Unit) { load(chapterIndex) }

    // 搜索结果选中后：用渲染后的行位置精确滚动（不再用字符占比估算）
    LaunchedEffect(searchTarget) {
        if (searchTarget >= 0 && body.isNotBlank()) {
            kotlinx.coroutines.delay(100)
            val max = scrollState.maxValue
            if (max > 0) {
                val targetY = bodyViewHolder[0]?.yForTextIndex(searchTarget)
                val target = targetY?.roundToInt() ?: (max * (
                        searchTarget.toFloat() / body.length.coerceAtLeast(1)
                        )).toInt()
                scrollState.animateScrollTo(target.coerceIn(0, max))
            }
            onSearchTargetConsumed()
        }
    }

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
    val autoContent = if (panelColor.luminance() > 0.5f) Color.Black else Color.White
    val panelContent = if (textColorInt != 0) Color(textColorInt) else autoContent
    val controlContent = autoContent
    // 正文左右距屏幕边各 9dp
    val sidePadding = 9.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(300.dp)
            .background(panelColor)
            .padding(horizontal = sidePadding),
    ) {
        if (ReadBook.book == null || chapterCount <= 0) {
            Text(
                text = stringResource(R.string.annotation_no_book),
                modifier = Modifier.fillMaxWidth().height(120.dp).padding(16.dp),
                style = LegadoTheme.typography.bodyMedium,
                color = panelContent,
            )
        } else {
            // 章节标题居中显示：字号与注释正文一致、仅加粗，按屏幕密度固定换算，
            // 不随系统/界面字体缩放，避免和注释正文字号设置脱节。
            if (chapterTitle.isNotBlank()) {
                val titleDensity = androidx.compose.ui.platform.LocalDensity.current
                val titleSize = with(titleDensity) { fontSize.dp.toSp() }
                Text(
                    text = chapterTitle,
                    style = LegadoTheme.typography.titleSmall.copy(
                        fontSize = titleSize,
                        lineHeight = titleSize * 1.3f,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    ),
                    color = panelContent,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                )
            }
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
            // 注释字号只由面板里的字号设置决定，不跟随系统/UI 字体缩放。
            val bodySize = fontSize.toFloat() * density.density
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
                            bodyViewHolder[0] = this
                            setContent(body, panelContent.toArgb(), bodySize, bodyTypeface)
                        }
                    },
                    update = { view ->
                        bodyViewHolder[0] = view
                        view.setContent(body, panelContent.toArgb(), bodySize, bodyTypeface)
                    },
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
                    Icon(Icons.Default.ArrowBack, contentDescription = null, tint = controlContent)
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
                            inactiveTrackColor = controlContent.copy(alpha = 0.25f),
                            inactiveTickColor = controlContent.copy(alpha = 0.25f),
                            activeTickColor = Color(fabColorInt),
                        ),
                    )
                    Text(
                        text = stringResource(R.string.annotation_chapter_progress, chapterIndex + 1, chapterCount),
                        style = LegadoTheme.typography.labelMedium,
                        color = controlContent,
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
                    Icon(Icons.Default.ArrowForward, contentDescription = null, tint = controlContent)
                }
                // 搜索按钮：打开大弹窗搜索注释内容
                IconButton(onClick = { onOpenSearch(body) }) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = controlContent)
                }
                // 设置按钮：颜色、字号、字重、字体都在这里
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = controlContent)
                }
            }
        }
    }
}

/** 注释窗全文搜索大弹窗：输入框 + 结果列表，点结果跳到正文对应位置。 */
@Composable
private fun AnnotationSearchDialog(
    body: String,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    data class Hit(val index: Int, val snippet: String, val percent: Int)
    val hits = remember(query, body) {
        if (query.isBlank() || body.isBlank()) emptyList()
        else {
            val result = mutableListOf<Hit>()
            ChineseUtils.findVariantRanges(body, query, ignoreCase = true)
                .take(500)
                .forEach { match ->
                    val i = match.start
                    val start = (i - 20).coerceAtLeast(0)
                    val end = (match.endExclusive + 20).coerceAtMost(body.length)
                    val snippet = (if (start > 0) "…" else "") +
                            body.substring(start, end).replace("\n", " ") +
                            (if (end < body.length) "…" else "")
                    val pct = (i * 100 / body.length.coerceAtLeast(1))
                    result += Hit(i, snippet, pct)
                }
            result
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = LegadoTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.annotation_search_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.annotation_search_result_count, hits.size),
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(hits) { idx, hit ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(hit.index) }
                                .padding(vertical = 6.dp),
                        ) {
                            val full = "${idx + 1}. ${hit.snippet}"
                            val annotated = androidx.compose.ui.text.buildAnnotatedString {
                                append(full)
                                if (query.isNotBlank()) {
                                    val prefixLength = "${idx + 1}. ".length
                                    ChineseUtils.findVariantRanges(hit.snippet, query, ignoreCase = true)
                                        .forEach { match ->
                                            addStyle(
                                                style = androidx.compose.ui.text.SpanStyle(
                                                    color = LegadoTheme.colorScheme.primary,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                                    background = LegadoTheme.colorScheme.primaryContainer,
                                                ),
                                                start = prefixLength + match.start,
                                                end = prefixLength + match.endExclusive,
                                            )
                                        }
                                }
                            }
                            Text(
                                text = annotated,
                                style = LegadoTheme.typography.bodySmall,
                                color = LegadoTheme.colorScheme.onSurface,
                                maxLines = 3,
                            )
                            Text(
                                stringResource(R.string.annotation_search_position, hit.percent),
                                style = LegadoTheme.typography.labelSmall,
                                color = LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
