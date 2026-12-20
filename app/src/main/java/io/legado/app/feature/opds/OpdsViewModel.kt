package io.legado.app.feature.opds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.feature.opds.model.OpdsEntry
import io.legado.app.feature.opds.model.OpdsFeed
import io.legado.app.feature.opds.model.OpdsRepository
import io.legado.app.feature.opds.model.OpdsServer
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OpdsViewModel(
    private val otherSettingsGateway: OtherSettingsGateway,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OpdsUiState())
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<OpdsEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    /** 每个元素是当前目录的 URL 与显示名。 */
    private val stack = mutableListOf<Pair<String, String>>()
    private var searchTemplate: String? = null
    private var nextPageUrl: String? = null
    private var searchJob: Job? = null

    fun onIntent(intent: OpdsIntent) {
        when (intent) {
            OpdsIntent.Initialize -> initialize()
            OpdsIntent.Refresh -> refresh()
            OpdsIntent.NavigateBack -> navigateBack()
            is OpdsIntent.NavigateToLevel -> navigateToLevel(intent.level)
            is OpdsIntent.OpenEntry -> openEntry(intent.entry)
            OpdsIntent.LoadNextPage -> loadNextPage()
            is OpdsIntent.ToggleSearch -> toggleSearch(intent.enabled)
            is OpdsIntent.SetSearchKey -> _uiState.update { it.copy(searchKey = intent.key) }
            is OpdsIntent.SubmitSearch -> submitSearch(intent.key)
            is OpdsIntent.Download -> download(intent.entry)
            is OpdsIntent.AddServer -> addServer(intent.name, intent.url)
            is OpdsIntent.SelectServer -> selectServer(intent.url)
            is OpdsIntent.DeleteServer -> deleteServer(intent.url)
            OpdsIntent.DismissError -> _uiState.update { it.copy(errorMessage = null) }
        }
    }

    private fun servers(): List<OpdsServer> {
        val settings = otherSettingsGateway.currentSettings
        val builtIn = OpdsRepository.builtInServer
        val custom = OpdsRepository.parseServers(settings.opdsServers)
            .filter { it.url != builtIn.url }
            .distinctBy { it.url }
        return listOf(builtIn) + custom
    }

    private fun customServers(servers: List<OpdsServer>): List<OpdsServer> =
        servers.filter { it.url != OpdsRepository.builtInServer.url }

    private fun persistServers(custom: List<OpdsServer>, currentUrl: String) {
        viewModelScope.launch {
            otherSettingsGateway.update {
                it.copy(
                    opdsServers = OpdsRepository.serializeServers(custom),
                    opdsCurrentServer = currentUrl,
                )
            }
        }
    }

    private fun initialize() {
        if (stack.isNotEmpty() || _uiState.value.isLoading) return
        val all = servers()
        val current = all.firstOrNull {
            it.url == otherSettingsGateway.currentSettings.opdsCurrentServer
        } ?: all.first()
        stack += current.url to current.name
        _uiState.update {
            it.copy(
                servers = all.toImmutableList(),
                currentServerUrl = current.url,
            )
        }
        loadCurrent()
    }

    private fun addServer(rawName: String, rawUrl: String) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            _effects.tryEmit(OpdsEffect.ShowToastRes(R.string.opds_server_invalid))
            return
        }
        val url = if (trimmedUrl.startsWith("http://", true) ||
            trimmedUrl.startsWith("https://", true)
        ) {
            trimmedUrl
        } else {
            "https://$trimmedUrl"
        }
        val host = runCatching { java.net.URI(url).host }.getOrNull()
        if (host.isNullOrBlank()) {
            _effects.tryEmit(OpdsEffect.ShowToastRes(R.string.opds_server_invalid))
            return
        }
        val name = rawName.trim().ifEmpty { host }
        val builtIn = OpdsRepository.builtInServer
        if (url == builtIn.url || url == builtIn.url + "/") {
            selectServer(builtIn.url)
            return
        }
        val all = servers().toMutableList()
        val custom = customServers(all).toMutableList()
        val existingIndex = custom.indexOfFirst { it.url == url }
        val server = OpdsServer(name = name, url = url)
        if (existingIndex >= 0) {
            custom[existingIndex] = server
        } else {
            custom += server
        }
        val updatedAll = listOf(builtIn) + custom
        persistServers(custom, url)
        _uiState.update {
            it.copy(
                servers = updatedAll.toImmutableList(),
                currentServerUrl = url,
            )
        }
        switchTo(server, custom)
    }

    private fun selectServer(url: String) {
        val server = _uiState.value.servers.firstOrNull { it.url == url } ?: return
        if (server.url == _uiState.value.currentServerUrl && stack.size == 1) return
        val custom = customServers(_uiState.value.servers)
        persistServers(custom, server.url)
        _uiState.update { it.copy(currentServerUrl = server.url) }
        switchTo(server, custom)
    }

    private fun deleteServer(url: String) {
        if (url == OpdsRepository.builtInServer.url) return
        val custom = customServers(_uiState.value.servers).filterNot { it.url == url }
        val builtIn = OpdsRepository.builtInServer
        val updatedAll = listOf(builtIn) + custom
        val current = _uiState.value.currentServerUrl
        val nextCurrent = if (current == url) builtIn else {
            _uiState.value.servers.firstOrNull { it.url == current } ?: builtIn
        }
        persistServers(custom, nextCurrent.url)
        _uiState.update {
            it.copy(
                servers = updatedAll.toImmutableList(),
                currentServerUrl = nextCurrent.url,
            )
        }
        if (current == url) switchTo(builtIn, custom)
    }

    private fun switchTo(server: OpdsServer, custom: List<OpdsServer>) {
        searchJob?.cancel()
        searchTemplate = null
        stack.clear()
        stack += server.url to server.name
        _uiState.update {
            it.copy(
                title = server.name,
                items = persistentListOf(),
                searchKey = "",
                searchMode = false,
                searchTemplate = null,
                pathNames = stack.map { p -> p.second }.toImmutableList(),
                canGoBack = false,
                servers = (listOf(OpdsRepository.builtInServer) + custom).toImmutableList(),
                currentServerUrl = server.url,
            )
        }
        loadCurrent()
    }

    private fun refresh() {
        loadCurrent()
    }

    private fun loadCurrent() {
        val url = stack.lastOrNull()?.first ?: return
        searchJob?.cancel()
        nextPageUrl = null
        _uiState.update { it.copy(isLoading = true, nextPageUrl = null, errorMessage = null) }
        viewModelScope.launch {
            runCatching { OpdsRepository.loadFeed(url) }
                .onSuccess { feed -> applyFeed(feed, isSearch = false) }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "加载失败")
                    }
                }
        }
    }

    private fun applyFeed(feed: OpdsFeed, isSearch: Boolean) {
        if (feed.searchTemplate != null) searchTemplate = feed.searchTemplate
        nextPageUrl = feed.nextPageUrl
        _uiState.update {
            it.copy(
                title = if (isSearch) "搜索结果" else feed.title.ifBlank { stack.lastOrNull()?.second ?: "" },
                items = feed.entries.map { e -> OpdsItemUi(e) }.toImmutableList(),
                pathNames = stack.map { p -> p.second }.toImmutableList(),
                canGoBack = stack.size > 1,
                isLoading = false,
                searchMode = isSearch,
                searchTemplate = searchTemplate,
                nextPageUrl = nextPageUrl,
            )
        }
    }

    private fun openEntry(entry: OpdsEntry) {
        if (entry.isDirectory) {
            stack += entry.href to entry.title
            _uiState.update {
                it.copy(
                    searchKey = "",
                    searchMode = false,
                )
            }
            loadCurrent()
        } else {
            onIntent(OpdsIntent.Download(entry))
        }
    }

    private fun loadNextPage() {
        val next = nextPageUrl ?: return
        if (_uiState.value.isLoading) return
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        searchJob = viewModelScope.launch {
            runCatching { OpdsRepository.loadFeed(next) }
                .onSuccess { feed ->
                    nextPageUrl = feed.nextPageUrl
                    _uiState.update { state ->
                        val existing = state.items.map { it.entry.href }.toMutableSet()
                        val more = feed.entries
                            .filter { existing.add(it.href) }
                            .map { OpdsItemUi(it) }
                        state.copy(
                            items = (state.items + more).toImmutableList(),
                            nextPageUrl = nextPageUrl,
                            isLoading = false,
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "加载失败")
                    }
                }
        }
    }

    private fun navigateBack() {
        if (stack.size <= 1) return
        stack.removeAt(stack.lastIndex)
        _uiState.update { it.copy(searchKey = "", searchMode = false) }
        loadCurrent()
    }

    private fun navigateToLevel(level: Int) {
        if (level !in stack.indices || level == stack.lastIndex) return
        while (stack.size > level + 1) stack.removeAt(stack.lastIndex)
        _uiState.update { it.copy(searchKey = "", searchMode = false) }
        loadCurrent()
    }

    private fun toggleSearch(enabled: Boolean) {
        _uiState.update {
            it.copy(
                searchMode = enabled,
                searchKey = if (enabled) it.searchKey else "",
                title = if (enabled) "搜索" else it.title,
            )
        }
        if (!enabled) {
            searchJob?.cancel()
            if (stack.isNotEmpty()) loadCurrent()
        }
    }

    private fun submitSearch(key: String) {
        val template = searchTemplate
        if (template.isNullOrBlank() || key.isBlank()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val url = withContext(Dispatchers.IO) {
                OpdsRepository.buildSearchUrl(template, key)
            }
            runCatching { OpdsRepository.loadFeed(url) }
                .onSuccess { feed ->
                    applyFeed(feed, isSearch = true)
                    _uiState.update { it.copy(title = "搜索: $key") }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "搜索失败")
                    }
                }
        }
    }

    private fun download(entry: OpdsEntry) {
        viewModelScope.launch {
            _effects.tryEmit(OpdsEffect.ShowToast("正在下载: ${entry.title}"))
            OpdsRepository.downloadToShelf(entry)
                .onSuccess { name -> _effects.tryEmit(OpdsEffect.Downloaded(name)) }
                .onFailure { e ->
                    _effects.tryEmit(
                        OpdsEffect.ShowToast("下载失败: ${e.localizedMessage ?: "未知错误"}")
                    )
                }
        }
    }
}
