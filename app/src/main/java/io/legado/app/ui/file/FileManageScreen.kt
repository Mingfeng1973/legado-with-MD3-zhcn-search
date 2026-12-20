package io.legado.app.ui.file

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.SearchBar
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.ui.widget.components.topbar.TopBarTextActionButton
import io.legado.app.utils.ConvertUtils

/**
 * 应用内文件/文件夹选择器（Compose 版）。保留旧 Intent 约定：选文件夹模式通过
 * [FileManageActivity.EXTRA_PICK_FOLDER] 开启，选中后以
 * [FileManageActivity.EXTRA_PICKED_FOLDER_PATH] 回传。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileManageScreen(
    state: FileManageUiState,
    onIntent: (FileManageIntent) -> Unit,
    onBack: () -> Unit,
    onPickCurrentFolder: () -> Unit,
    onOpenFile: (FilePickerEntry) -> Unit,
) {
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    var pendingDelete by remember { mutableStateOf<FilePickerEntry?>(null) }

    BackHandler(enabled = state.canGoBack) { onIntent(FileManageIntent.GoBack) }
    BackHandler(enabled = !state.canGoBack) { onBack() }

    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                GlassMediumFlexibleTopAppBar(
                    title = if (state.pickFolderMode) {
                        stringResource(R.string.select_folder)
                    } else {
                        stringResource(R.string.file_manage)
                    },
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        TopBarNavigationButton(onClick = {
                            if (state.canGoBack) onIntent(FileManageIntent.GoBack) else onBack()
                        })
                    },
                    actions = {
                        TopBarActionButton(
                            onClick = { onIntent(FileManageIntent.ToggleSearch(!state.isSearch)) },
                            imageVector = if (state.isSearch) Icons.Default.Close else AppIcons.Search,
                            contentDescription = stringResource(
                                if (state.isSearch) R.string.cancel else R.string.search
                            ),
                        )
                        if (state.pickFolderMode) {
                            TopBarTextActionButton(
                                onClick = onPickCurrentFolder,
                                text = stringResource(R.string.select_folder),
                                contentDescription = stringResource(R.string.select_folder),
                            )
                        }
                    },
                )
                AnimatedVisibility(
                    visible = state.isSearch,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    SearchBar(
                        query = state.searchKey,
                        onQueryChange = { onIntent(FileManageIntent.SetSearchQuery(it)) },
                        placeholder = stringResource(R.string.search_placeholder),
                        modifier = Modifier.padding(horizontal = 16.dp),
                        autoFocus = true,
                        onClear = { onIntent(FileManageIntent.SetSearchQuery("")) },
                    )
                }
                FilePathBar(
                    pathNames = state.pathNames,
                    onNavigateToLevel = { onIntent(FileManageIntent.NavigateToLevel(it)) },
                    onNavigateToRoot = { onIntent(FileManageIntent.NavigateToRoot) },
                )
            }
        },
    ) { padding ->
        when {
            state.isLoading && state.items.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    AppCircularProgressIndicator()
                }
            }
            state.items.isEmpty() -> {
                EmptyMessage(
                    message = stringResource(R.string.empty),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                        start = 16.dp,
                        end = 16.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(state.items, key = { it.file.absolutePath + "|" + it.isParent }) { entry ->
                        FileEntryItem(
                            entry = entry,
                            onClick = {
                                if (entry.isParent || entry.isDirectory) {
                                    onIntent(FileManageIntent.OpenEntry(entry))
                                } else if (!state.pickFolderMode) {
                                    // 选文件夹模式只选目录，点文件不打开外部应用
                                    onOpenFile(entry)
                                }
                            },
                            onLongClick = if (state.pickFolderMode || entry.isParent) null else {
                                { pendingDelete = entry }
                            },
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { entry ->
        AppAlertDialog(
            show = true,
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.del_file),
            text = stringResource(R.string.sure_del_file),
            confirmText = stringResource(R.string.ok),
            onConfirm = {
                onIntent(FileManageIntent.DeleteFile(entry))
                pendingDelete = null
            },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun FilePathBar(
    pathNames: List<String>,
    onNavigateToLevel: (Int) -> Unit,
    onNavigateToRoot: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassCard(
            modifier = Modifier.weight(1f),
            containerColor = LegadoTheme.colorScheme.surfaceContainer,
        ) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "root") {
                    AppText(
                        text = "root",
                        style = LegadoTheme.typography.labelSmall,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(shape)
                            .clickable { onNavigateToRoot() }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = LegadoTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                }
                itemsIndexed(pathNames) { index, name ->
                    val isLast = index == pathNames.lastIndex
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppText(
                            text = name,
                            style = LegadoTheme.typography.labelSmall,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isLast) LegadoTheme.colorScheme.primary
                            else LegadoTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(shape)
                                .then(if (!isLast) Modifier.clickable { onNavigateToLevel(index) } else Modifier)
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        if (!isLast) {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = LegadoTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileEntryItem(
    entry: FilePickerEntry,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        onLongClick = onLongClick,
        containerColor = LegadoTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(
                imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Outlined.Description,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (entry.isDirectory) LegadoTheme.colorScheme.primary
                else LegadoTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                AppText(
                    text = entry.name,
                    style = LegadoTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!entry.isDirectory) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        TextCard(
                            text = entry.name.substringAfterLast('.', "").uppercase(),
                            textStyle = LegadoTheme.typography.labelSmall,
                            horizontalPadding = 4.dp,
                            verticalPadding = 1.dp,
                            cornerRadius = 4.dp,
                            icon = null,
                            backgroundColor = LegadoTheme.colorScheme.surfaceContainerHighest,
                        )
                        Spacer(Modifier.width(6.dp))
                        AppText(
                            text = ConvertUtils.formatFileSize(entry.file.length()),
                            style = LegadoTheme.typography.labelSmall,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
