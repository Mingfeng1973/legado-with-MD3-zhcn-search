package io.legado.app.feature.opds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.feature.opds.model.OpdsEntry
import io.legado.app.feature.opds.model.OpdsFeed
import io.legado.app.feature.opds.model.OpdsRepository
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OpdsViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(OpdsUiState())
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<OpdsEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    /** 每个元素是当前目录的 URL 与显示名。 */
    private val stack = mutableListOf<Pair<String, String>>()
    private var searchTemplate: String? = null
    private var searchJob: kotlinx.coroutines.Job? = null

    fun onIntent(intent: OpdsIntent) {
        when (intent) {
            OpdsIntent.Initialize -> initialize()
            OpdsIntent.Refresh -> refresh()
            OpdsIntent.NavigateBack -> navigateBack()
            is OpdsIntent.NavigateToLevel -> navigateToLevel(intent.level)
            is OpdsIntent.OpenEntry -> openEntry(intent.entry)
            is OpdsIntent.ToggleSearch -> toggleSearch(intent.enabled)
            is OpdsIntent.SetSearchKey -> _uiState.update { it.copy(searchKey = intent.key) }
            is OpdsIntent.SubmitSearch -> submitSearch(intent.key)
            is OpdsIntent.Download -> download(intent.entry)
            OpdsIntent.DismissError -> _uiState.update { it.copy(errorMessage = null) }
        }
    }

    private fun initialize() {
        if (stack.isNotEmpty() || _uiState.value.isLoading) return
        stack += OpdsRepository.DEFAULT_CATALOG_URL to OpdsRepository.CATALOG_NAME
        loadCurrent()
    }

    private fun refresh() {
        loadCurrent()
    }

    private fun loadCurrent() {
        val url = stack.lastOrNull()?.first ?: return
        searchJob?.cancel()
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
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
        _uiState.update {
            it.copy(
                title = if (isSearch) "搜索结果" else feed.title.ifBlank { stack.lastOrNull()?.second ?: "" },
                items = feed.entries.map { e -> OpdsItemUi(e) }.toImmutableList(),
                pathNames = stack.map { p -> p.second }.toImmutableList(),
                canGoBack = stack.size > 1,
                isLoading = false,
                searchMode = isSearch,
                searchTemplate = searchTemplate,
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
