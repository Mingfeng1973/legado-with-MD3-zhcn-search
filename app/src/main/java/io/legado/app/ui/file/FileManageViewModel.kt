package io.legado.app.ui.file

import android.app.Application
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import io.legado.app.base.BaseViewModel
import io.legado.app.ui.widget.components.list.InteractionState
import io.legado.app.ui.widget.components.list.ListUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 文件选择器的一项：目录或文件，[isParent] 表示“..”返回上一级的入口。 */
@Immutable
data class FilePickerEntry(
    val file: File,
    val isParent: Boolean = false,
) {
    val isDirectory: Boolean get() = file.isDirectory
    val name: String get() = if (isParent) ".." else file.name
}

@Immutable
data class FileManageUiState(
    override val items: List<FilePickerEntry> = emptyList(),
    override val selectedIds: Set<Any> = emptySet(),
    override val searchKey: String = "",
    val interaction: InteractionState = InteractionState(isLoading = true),
    /** 根目录到当前目录的逐级路径；最后一项是当前目录名。 */
    val pathNames: List<String> = emptyList(),
    val canGoBack: Boolean = false,
    /** 应用内选文件夹模式的标题与“选择当前文件夹”操作可见性。 */
    val pickFolderMode: Boolean = false,
) : ListUiState<FilePickerEntry> {
    override val isSearch: Boolean get() = interaction.isSearchMode
    override val isLoading: Boolean get() = interaction.isLoading
}

sealed interface FileManageIntent {
    data object Load : FileManageIntent
    data object GoBack : FileManageIntent
    data class OpenEntry(val entry: FilePickerEntry) : FileManageIntent
    data class NavigateToLevel(val level: Int) : FileManageIntent
    data object NavigateToRoot : FileManageIntent
    data class ToggleSearch(val enabled: Boolean) : FileManageIntent
    data class SetSearchQuery(val query: String) : FileManageIntent
    data class DeleteFile(val entry: FilePickerEntry) : FileManageIntent
}

/**
 * 应用内文件选择器状态宿主。列表、路径与搜索都裁剪成可渲染状态，界面只负责绘制与点击。
 */
class FileManageViewModel(application: Application) : BaseViewModel(application) {

    private val _uiState = MutableStateFlow(FileManageUiState())
    val uiState: StateFlow<FileManageUiState> = _uiState.asStateFlow()

    private var allEntries: List<FilePickerEntry> = emptyList()
    private var pendingJob: Job? = null
    private var initialized = false

    private val pathStack = mutableListOf<File>()

    /**
     * 根目录：默认应用外部文件目录的上级；选文件夹模式若已有“所有文件访问”权限，
     * 则以存储根为起点，才能浏览到下载/书籍等目录。
     */
    var rootDir: File = context.getExternalFilesDir(null)?.parentFile ?: File("/")
        private set
    private var pickFolderMode = false

    val lastDir: File
        get() = pathStack.lastOrNull() ?: rootDir

    fun initialize(usePickerMode: Boolean) {
        if (initialized) return
        initialized = true
        pickFolderMode = usePickerMode
        rootDir = if (usePickerMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Environment.isExternalStorageManager()
        ) {
            Environment.getExternalStorageDirectory()
        } else {
            context.getExternalFilesDir(null)?.parentFile ?: File("/")
        }
        _uiState.update { it.copy(pickFolderMode = usePickerMode) }
        load(rootDir)
    }

    fun onIntent(intent: FileManageIntent) {
        when (intent) {
            FileManageIntent.Load -> load(currentDir)
            FileManageIntent.GoBack -> goBack()
            is FileManageIntent.OpenEntry -> openEntry(intent.entry)
            is FileManageIntent.NavigateToLevel -> navigateToLevel(intent.level)
            FileManageIntent.NavigateToRoot -> {
                pathStack.clear()
                load(rootDir)
            }
            is FileManageIntent.ToggleSearch -> {
                val enabled = intent.enabled
                _uiState.update {
                    it.copy(
                        interaction = it.interaction.copy(isSearchMode = enabled),
                        searchKey = if (enabled) it.searchKey else "",
                    )
                }
                applyFilter()
            }
            is FileManageIntent.SetSearchQuery -> {
                _uiState.update { it.copy(searchKey = intent.query) }
                applyFilter()
            }
            is FileManageIntent.DeleteFile -> deleteFile(intent.entry.file)
        }
    }

    private val currentDir: File
        get() = pathStack.lastOrNull() ?: rootDir

    private fun load(dir: File?) {
        pendingJob?.cancel()
        pendingJob = viewModelScope.launch {
            _uiState.update { it.copy(interaction = it.interaction.copy(isLoading = true)) }
            val entries = withContext(Dispatchers.IO) { listEntries(dir) }
            allEntries = entries
            _uiState.update {
                it.copy(
                    pathNames = pathStack.map { d -> d.name },
                    canGoBack = pathStack.isNotEmpty(),
                    interaction = it.interaction.copy(isLoading = false),
                )
            }
            applyFilter()
        }
    }

    private fun applyFilter() {
        val query = _uiState.value.searchKey
        val filtered = if (query.isEmpty()) {
            allEntries
        } else {
            allEntries.filter { it.isParent || it.name.contains(query) }
        }
        _uiState.update { it.copy(items = filtered) }
    }

    private fun listEntries(dir: File?): List<FilePickerEntry> {
        dir ?: return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        val sorted = children.sortedWith(compareBy({ it.isFile }, { it.name }))
            .map { FilePickerEntry(it) }
        return if (dir == rootDir) sorted else listOf(FilePickerEntry(dir, isParent = true)) + sorted
    }

    private fun openEntry(entry: FilePickerEntry) {
        when {
            entry.isParent -> goBack()
            entry.isDirectory -> {
                pathStack += entry.file
                load(entry.file)
            }
            else -> Unit
        }
    }

    private fun goBack() {
        if (pathStack.isEmpty()) return
        pathStack.removeAt(pathStack.lastIndex)
        load(currentDir)
    }

    private fun navigateToLevel(level: Int) {
        if (level !in pathStack.indices) return
        val keep = pathStack.subList(0, level + 1).toList()
        pathStack.clear()
        pathStack.addAll(keep)
        load(currentDir)
    }

    private fun deleteFile(file: File) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { file.delete() }
            load(currentDir)
        }
    }
}
