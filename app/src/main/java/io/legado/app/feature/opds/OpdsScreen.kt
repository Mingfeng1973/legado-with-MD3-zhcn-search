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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.feature.opds.model.OpdsRepository
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.EmptyMessage
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.SmallTonalButton
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.list.ListScaffold
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.progressIndicator.AppCircularProgressIndicator
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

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
    val resources = LocalResources.current
    var showAddServer by remember { mutableStateOf(false) }
    var newServerUrl by remember { mutableStateOf("") }
    var newServerName by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val addServerUrlValid = runCatching {
        val raw = newServerUrl.trim()
        if (raw.isEmpty()) false else {
            val normalized = if (raw.startsWith("http://", true) ||
                raw.startsWith("https://", true)
            ) {
                raw
            } else {
                "https://$raw"
            }
            !java.net.URI(normalized).host.isNullOrBlank()
        }
    }.getOrDefault(false)

    LaunchedEffect(Unit) { onIntent(OpdsIntent.Initialize) }
    LaunchedEffect(Unit) {
        effects.collect { effect ->
            when (effect) {
                is OpdsEffect.ShowToast -> context.toastOnUi(effect.message)
                is OpdsEffect.ShowToastRes -> context.toastOnUi(resources.getString(effect.resId))
                is OpdsEffect.Downloaded -> context.toastOnUi(
                    resources.getString(R.string.opds_downloaded, effect.title)
                )
            }
        }
    }

    if (showAddServer) {
        AppAlertDialog(
            show = true,
            onDismissRequest = { showAddServer = false },
            title = stringResource(R.string.opds_add_server),
            confirmText = stringResource(R.string.ok),
            confirmEnabled = addServerUrlValid,
            onConfirm = {
                onIntent(OpdsIntent.AddServer(newServerName, newServerUrl))
                showAddServer = false
                newServerName = ""
                newServerUrl = ""
            },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { showAddServer = false },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppTextField(
                        value = newServerUrl,
                        onValueChange = { newServerUrl = it },
                        label = stringResource(R.string.opds_server_url),
                        singleLine = true,
                        isError = newServerUrl.isNotBlank() && !addServerUrlValid,
                        supportingText = if (newServerUrl.isNotBlank() && !addServerUrlValid) {
                            {
                                AppText(
                                    text = stringResource(R.string.opds_server_invalid),
                                    style = LegadoTheme.typography.labelSmall,
                                    color = LegadoTheme.colorScheme.error,
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppTextField(
                        value = newServerName,
                        onValueChange = { newServerName = it },
                        label = stringResource(R.string.opds_server_name),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
        )
    }
    if (showDeleteConfirm) {
        AppAlertDialog(
            show = true,
            onDismissRequest = { showDeleteConfirm = false },
            title = stringResource(R.string.opds_delete_server),
            text = stringResource(R.string.opds_delete_server_confirm),
            confirmText = stringResource(R.string.ok),
            onConfirm = {
                onIntent(OpdsIntent.DeleteServer(state.currentServerUrl))
                showDeleteConfirm = false
            },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { showDeleteConfirm = false },
        )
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
        topBarActions = {
            TopBarActionButton(
                onClick = { showAddServer = true },
                imageVector = AppIcons.Add,
                contentDescription = stringResource(R.string.opds_add_server),
            )
        },
        menuGroups = persistentListOf(
            AppActionGroup(
                id = "opds_servers",
                actions = state.servers.map { server ->
                    AppAction(
                        id = "opds_server:${server.url}",
                        label = server.name.ifBlank { server.url },
                        selected = server.url == state.currentServerUrl,
                    )
                }.toImmutableList(),
            ),
            AppActionGroup(
                id = "opds_actions",
                actions = buildList {
                    add(AppAction("opds_add_server", stringResource(R.string.opds_add_server)))
                    if (state.currentServerUrl != OpdsRepository.builtInServer.url) {
                        add(
                            AppAction(
                                id = "opds_delete_server",
                                label = stringResource(R.string.opds_delete_server),
                                destructive = true,
                            )
                        )
                    }
                }.toImmutableList(),
            ),
        ),
        onMenuAction = { id ->
            when {
                id == "opds_add_server" -> showAddServer = true
                id == "opds_delete_server" -> showDeleteConfirm = true
                id.startsWith("opds_server:") ->
                    onIntent(OpdsIntent.SelectServer(id.removePrefix("opds_server:")))
            }
        },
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
                        itemsIndexed(
                            items = state.items,
                            key = { index, item -> "${index}:${item.key}" },
                        ) { _, item ->
                            OpdsItem(
                                item = item,
                                onClick = { onIntent(OpdsIntent.OpenEntry(item.entry)) },
                                onDownload = { onIntent(OpdsIntent.Download(item.entry)) },
                            )
                        }
                        if (state.nextPageUrl != null) {
                            item(key = "opds_load_more") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.isLoading) {
                                        AppCircularProgressIndicator(modifier = Modifier.size(24.dp))
                                    } else {
                                        SmallTonalButton(
                                            onClick = { onIntent(OpdsIntent.LoadNextPage) },
                                            text = stringResource(R.string.opds_load_more),
                                            contentDescription = stringResource(R.string.opds_load_more),
                                        )
                                    }
                                }
                            }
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
