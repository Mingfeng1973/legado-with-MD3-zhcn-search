package io.legado.app.feature.opds

import androidx.compose.runtime.Immutable
import io.legado.app.feature.opds.model.OpdsEntry
import io.legado.app.feature.opds.model.OpdsServer
import io.legado.app.ui.widget.components.list.ListUiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** OPDS 列表项。 */
@Immutable
data class OpdsItemUi(
    val entry: OpdsEntry,
    val key: String = entry.href,
)

@Immutable
data class OpdsUiState(
    val title: String = "",
    override val items: ImmutableList<OpdsItemUi> = persistentListOf(),
    /** 目录层级名称栈，最后一项是当前目录。 */
    val pathNames: ImmutableList<String> = persistentListOf(),
    val canGoBack: Boolean = false,
    override val isLoading: Boolean = false,
    override val searchKey: String = "",
    private val searchMode: Boolean = false,
    /** 搜索模板由根 feed 提供；为空表示服务器不支持搜索。 */
    val searchTemplate: String? = null,
    /** 下一页 feed 地址；为空表示当前列表已到底。 */
    val nextPageUrl: String? = null,
    val errorMessage: String? = null,
    /** 可用 OPDS 服务器（内置 + 自定义）。 */
    val servers: ImmutableList<OpdsServer> = persistentListOf(),
    val currentServerUrl: String = "",
) : ListUiState<OpdsItemUi> {
    override val selectedIds: Set<Any> = emptySet()
    override val isSearch: Boolean get() = searchMode
}

sealed interface OpdsIntent {
    data object Initialize : OpdsIntent
    data object Refresh : OpdsIntent
    data object NavigateBack : OpdsIntent
    data class NavigateToLevel(val level: Int) : OpdsIntent
    data class OpenEntry(val entry: OpdsEntry) : OpdsIntent
    data class ToggleSearch(val enabled: Boolean) : OpdsIntent
    data class SetSearchKey(val key: String) : OpdsIntent
    data class SubmitSearch(val key: String) : OpdsIntent
    data object LoadNextPage : OpdsIntent
    data class Download(val entry: OpdsEntry) : OpdsIntent
    data class AddServer(val name: String, val url: String) : OpdsIntent
    data class SelectServer(val url: String) : OpdsIntent
    data class DeleteServer(val url: String) : OpdsIntent
    data object DismissError : OpdsIntent
}

sealed interface OpdsEffect {
    data class ShowToast(val message: String) : OpdsEffect
    data class ShowToastRes(val resId: Int) : OpdsEffect
    data class Downloaded(val title: String) : OpdsEffect
}
