package io.legado.app.ui.book.read

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.model.ReadBook
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.theme.LegadoTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 同一本书的“注释对照”抽屉：右下角悬浮按钮打开，底部半屏以内显示任意章节的纯文本，
 * 章节内可独立滚动，正文（Canvas）完全不受影响。
 *
 * 打开时默认定位到正文当前章节（[ReadBook.durChapterIndex]）。
 */
@Composable
fun AnnotationDrawer(
    onLoadChapter: suspend (Int) -> Pair<String, String>,
) {
    var showSheet by remember { mutableStateOf(false) }

    AnnotationFab(showSheet = showSheet) { showSheet = true }

    if (showSheet) {
        AnnotationSheet(
            onDismissRequest = { showSheet = false },
            onLoadChapter = onLoadChapter,
        )
    }
}

@Composable
private fun AnnotationFab(showSheet: Boolean, onClick: () -> Unit) {
    if (showSheet) return
    androidx.compose.material3.FloatingActionButton(
        onClick = onClick,
        containerColor = LegadoTheme.colorScheme.primaryContainer,
        contentColor = LegadoTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.padding(16.dp),
    ) {
        AppText(
            text = stringResource(R.string.annotation_fab_label),
            style = LegadoTheme.typography.titleSmall,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnnotationSheet(
    onDismissRequest: () -> Unit,
    onLoadChapter: suspend (Int) -> Pair<String, String>,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val chapterCount = ReadBook.chapterSize.coerceAtLeast(0)
    var chapterIndex by remember { mutableIntStateOf(ReadBook.durChapterIndex.coerceAtLeast(0)) }
    var content by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    val scrollState = rememberScrollState()

    fun load(index: Int) {
        if (chapterCount <= 0) {
            content = ""
            loading = false
            return
        }
        loading = true
        scope.launch {
            val (_, text) = onLoadChapter(index)
            content = text
            scrollState.animateScrollTo(0)
            loading = false
        }
    }

    LaunchedEffect(Unit) { load(chapterIndex) }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = LegadoTheme.colorScheme.surfaceContainer,
        contentColor = LegadoTheme.colorScheme.onSurface,
    ) {
        if (ReadBook.book == null || chapterCount <= 0) {
            Text(
                text = stringResource(R.string.annotation_no_book),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .padding(16.dp),
                style = LegadoTheme.typography.bodyMedium,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp) // 固定半屏以内，不占满屏幕
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = {
                        if (chapterIndex > 0) {
                            chapterIndex -= 1
                            load(chapterIndex)
                        }
                    }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = null)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Slider(
                            value = chapterIndex.toFloat(),
                            onValueChange = { chapterIndex = it.roundToInt().coerceIn(0, chapterCount - 1) },
                            onValueChangeFinished = { load(chapterIndex) },
                            valueRange = 0f..(chapterCount - 1).toFloat(),
                        )
                        Text(
                            text = stringResource(
                                R.string.annotation_chapter_progress,
                                chapterIndex + 1,
                                chapterCount,
                            ),
                            style = LegadoTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    IconButton(onClick = {
                        if (chapterIndex < chapterCount - 1) {
                            chapterIndex += 1
                            load(chapterIndex)
                        }
                    }) {
                        Icon(Icons.Default.ArrowForward, contentDescription = null)
                    }
                }

                val body = when {
                    loading -> stringResource(R.string.annotation_loading)
                    content.isBlank() -> stringResource(R.string.annotation_empty)
                    else -> content
                }
                Text(
                    text = body,
                    style = LegadoTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(scrollState)
                        .padding(bottom = 16.dp),
                )
            }
        }
    }
}
