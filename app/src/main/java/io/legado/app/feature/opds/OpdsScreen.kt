package io.legado.app.feature.opds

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.list.ListScaffold
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.utils.toastOnUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpdsScreen(
    state: OpdsUiState,
    onIntent: (OpdsIntent) -> Unit,
    effects: kotlinx.coroutines.flow.Flow<OpdsEffect>,
    onBack: () -> Unit,
) {
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    val context = LocalContext.current

    LaunchedEffect(Unit) { onIntent(OpdsIntent.Initialize) }
    LaunchedEffect(Unit) {
        effects.collect { effect ->
            when (effect) {
                is OpdsEffect.ShowToast -> context.toastOnUi(effect.message)
                is OpdsEffect.Downloaded -> context.toastOnUi(
                    context.getString(R.string.opds_downloaded, effect.title)
                )
            }
        }
    }

    ListScaffold(
        title = state.title.ifBlank { stringResource(R.string.opds_catalog) },
        state = state,
        scrollBehavior = scrollBehavior,
        onBackClick = onBack,
        onSearchToggle = { onIntent(OpdsIntent.ToggleSearch(it)) },
        onSearchQueryChange = { onIntent(OpdsIntent.SetSearchKey(it)) },
        onSearchSubmit = { onIntent(OpdsIntent.SubmitSearch(it)) },
        searchPlaceholder = stringResource(R.string.opds_search_hint),
        bottomContent = {
            OpdsPathBar(
                pathNames = state.pathNames,
                canGoBack = state.canGoBack,
                onNavigateBack = { onIntent(OpdsIntent.NavigateBack) },
                onNavigateToLevel = { onIntent(OpdsIntent.NavigateToLevel(it)) },
            )
        },
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            when {
                state.isLoading && state.items.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AppCircularProgressIndicator()
                    }
                }
                state.items.isEmpty() -> {
                    EmptyMessage(
                        message = stringResource(R.string.opds_empty),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(
                            horizontal = 12.dp,
                            vertical = 8.dp,
                        ),
                    ) {
                        items(state.items, key = { it.key }) { item ->
                            OpdsItem(
                                item = item,
                                onClick = { onIntent(OpdsIntent.OpenEntry(item.entry)) },
                                onDownload = { onIntent(OpdsIntent.Download(item.entry)) },
                            )
                        }
                    }
                }
            }
            state.errorMessage?.let { msg ->
                io.legado.app.ui.widget.components.alert.AppAlertDialog(
                    show = true,
                    onDismissRequest = { onIntent(OpdsIntent.DismissError) },
                    title = stringResource(R.string.opds_error),
                    text = msg,
                    confirmText = stringResource(R.string.ok),
                    onConfirm = { onIntent(OpdsIntent.DismissError) },
                )
            }
        }
    }
}

@Composable
private fun OpdsPathBar(
    pathNames: kotlinx.collections.immutable.ImmutableList<String>,
    canGoBack: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateToLevel: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoBack) {
            SmallTonalButton(
                onClick = onNavigateBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
            )
            Spacer(Modifier.width(8.dp))
        }
        GlassCard(
            modifier = Modifier.weight(1f),
            containerColor = LegadoTheme.colorScheme.surfaceContainer,
        ) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(pathNames) { index, name ->
                    val isLast = index == pathNames.lastIndex
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppText(
                            text = name,
                            style = LegadoTheme.typography.labelSmall,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isLast) LegadoTheme.colorScheme.primary
                            else LegadoTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(shape)
                                .then(if (!isLast) Modifier.clickable { onNavigateToLevel(index) } else Modifier)
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        if (!isLast) {
                            Icon(
                                Icons.Default.ChevronRight,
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
private fun OpdsItem(
    item: OpdsItemUi,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    val entry = item.entry
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        containerColor = LegadoTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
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
                    text = entry.title,
                    style = LegadoTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.author.isNotBlank()) {
                    AppText(
                        text = entry.author,
                        style = LegadoTheme.typography.labelSmall,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!entry.isDirectory) {
                androidx.compose.material3.IconButton(onClick = onDownload) {
                    AppIcon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = stringResource(R.string.opds_download),
                        modifier = Modifier.size(22.dp),
                        tint = LegadoTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
