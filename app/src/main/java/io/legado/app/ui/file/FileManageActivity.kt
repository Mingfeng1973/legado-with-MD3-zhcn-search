package io.legado.app.ui.file

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.AppConst
import io.legado.app.utils.openFileUri

/**
 * 应用内文件/文件夹选择器宿主。界面在 [FileManageScreen]（Compose），这里只保留
 * Android Intent/结果兼容与文件打开等平台动作。
 *
 * 选文件夹模式由 [EXTRA_PICK_FOLDER] 开启，通过 [EXTRA_PICKED_FOLDER_PATH] 回传所选目录。
 */
class FileManageActivity : BaseComposeActivity() {

    companion object {
        const val EXTRA_PICK_FOLDER = "pick_folder_mode"
        const val EXTRA_PICKED_FOLDER_PATH = "picked_folder_path"
    }

    private val viewModel: FileManageViewModel by viewModels()

    private val pickFolderMode: Boolean by lazy {
        intent.getBooleanExtra(EXTRA_PICK_FOLDER, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // BaseComposeActivity.onCreate 内会 setContent；先初始化 ViewModel 根目录与模式，
        // 让首帧组合就能拿到正确的状态。列表在 IO 线程加载，首个组合处于加载态。
        viewModel.initialize(pickFolderMode)
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsStateWithLifecycle()

        FileManageScreen(
            state = state,
            onIntent = viewModel::onIntent,
            onBack = { finish() },
            onPickCurrentFolder = { pickCurrentFolder() },
            onOpenFile = { entry -> openFile(entry) },
        )
    }

    private fun pickCurrentFolder() {
        val dir = viewModel.lastDir
        setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_PICKED_FOLDER_PATH, dir.absolutePath)
        )
        finish()
    }

    private fun openFile(entry: FilePickerEntry) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, AppConst.authority, entry.file)
            openFileUri(uri)
        }
    }
}
