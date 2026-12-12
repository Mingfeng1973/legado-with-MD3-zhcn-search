package io.legado.app.ui.book.read

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import io.legado.app.data.appDb
import io.legado.app.help.book.BookHelp
import io.legado.app.model.ReadBook
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.theme.LegadoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 同一本书的“注释对照”抽屉：右下角悬浮按钮打开，底部半屏显示任意章节的纯文本，
 * 章节内可独立滚动，正文（Canvas）完全不受影响。
 *
 * 打开时默认定位到正文当前章节（[ReadBook.durChapterIndex]）。
 */
@Composable
fun AnnotationDrawer() {
    var showSheet by remember { mutableStateOf(false) }

    AnnotationFab(showSheet = showSheet) { showSheet = true }

    if (showSheet) {
        AnnotationSheet(onDismissRequest = { showSheet = false })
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

@Composable
private fun AnnotationSheet(onDismissRequest: () -> Unit) {
    val book = ReadBook.book
    val scope = rememberCoroutineScope()
    val chapterCount = ReadBook.chapterSize.coerceAtLeast(0)
    var chapterIndex by remember { mutableIntStateOf(ReadBook.durChapterIndex.coerceAtLeast(0)) }
    var chapterTitle by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    val scrollState = rememberScrollState()

    fun load(index: Int) {
        if (book == null || chapterCount <= 0) {
            content = ""
            chapterTitle = ""
            loading = false
            return
        }
        loading = true
        scope.launch {
            val chapter = withContext(Dispatchers.IO) {
                appDb.bookChapterDao.getChapter(book.bookUrl, index)
            }
            val text = withContext(Dispatchers.IO) {
                chapter?.let { BookHelp.getContent(book, it) }
            }
            chapterTitle = chapter?.title.orEmpty()
            content = text.orEmpty()
            scrollState.animateScrollTo(0)
            loading = false
        }
    }

    // 首次打开时加载当前章节
    LaunchedEffect(Unit) { load(chapterIndex) }

    AppModalBottomSheet(
        show = true,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.annotation_drawer_title),
    ) {
        if (book == null || chapterCount <= 0) {
            Text(
                text = stringResource(R.string.annotation_no_book),
                modifier = Modifier.padding(16.dp),
                style = LegadoTheme.typography.bodyMedium,
            )
        } else {
        // 章节导航：上一章 / 滑块 / 下一章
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

        Text(
            text = chapterTitle,
            style = LegadoTheme.typography.titleMedium,
            modifier = Modifier.padding(vertical = 8.dp),
        )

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
                .heightIn(min = 200.dp)
                .verticalScroll(scrollState)
                .padding(bottom = 16.dp),
        )
        } // end else
    }
}
