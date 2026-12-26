package io.legado.app.ui.book.read

import android.net.Uri
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.help.book.StorageAccessPermission
import io.legado.app.model.ReadBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 书籍目录的存储授权与目录选择。
 *
 * 权限弹窗回调异步返回时仍要恢复原来的开书/目录重载动作，因此 pending 标记归本域；
 * 真正的目录加载、开书、打开系统目录选择器和持久化回调由宿主注入。
 */
class BooksDirPermissionDelegate(
    private val scope: CoroutineScope,
    private val otherSettingsGateway: OtherSettingsGateway,
    private val onReloadChapterList: (Book) -> Unit,
    private val onInitBook: (Book) -> Unit,
    private val onOpenPicker: () -> Unit,
) {

    private var pendingReloadChapterList = false

    fun requestBooksDirPicker(reloadChapterList: Boolean) {
        if (!StorageAccessPermission.hasAccess()) {
            pendingReloadChapterList = reloadChapterList
            StorageAccessPermission.request(
                onGranted = {
                    val book = ReadBook.book
                    if (book != null) {
                        if (reloadChapterList) onReloadChapterList(book)
                        else onInitBook(book)
                    }
                },
                onDenied = onOpenPicker,
            )
            return
        }
        pendingReloadChapterList = reloadChapterList
        onOpenPicker()
    }

    fun onBooksDirSelected(uri: Uri) {
        scope.launch {
            otherSettingsGateway.update { it.copy(defaultBookTreeUri = uri.toString()) }
        }
        val reloadChapterList = pendingReloadChapterList
        pendingReloadChapterList = false
        val book = ReadBook.book ?: return
        if (reloadChapterList) onReloadChapterList(book) else onInitBook(book)
    }
}
