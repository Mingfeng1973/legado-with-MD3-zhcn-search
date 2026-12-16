package io.legado.app.help.book

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import io.legado.app.help.config.LocalConfig
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import splitties.init.appCtx

/**
 * 统一存储访问授权。
 *
 * Android 11+ 申请“所有文件访问”（MANAGE_EXTERNAL_STORAGE），一次授权后应用可直接读写
 * 外部存储中的书籍与目录，不需要逐本弹出 SAF 文件夹选择框；低版本申请读写存储权限。
 */
object StorageAccessPermission {

    fun hasAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                appCtx,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    /** 首次启动（含升级后首次）只主动申请一次，用户拒绝后不再反复弹窗。 */
    fun requestIfNeeded() {
        if (LocalConfig.storagePermissionAsked) return
        LocalConfig.storagePermissionAsked = true
        if (hasAccess()) return
        request {}
    }

    /** 明确需要权限时发起申请；已有权限立即回调。 */
    fun request(onGranted: () -> Unit = {}, onDenied: () -> Unit = {}) {
        if (hasAccess()) {
            LocalBookUriCache.clear()
            onGranted()
            return
        }
        PermissionsCompat.Builder()
            .addPermissions(*Permissions.Group.STORAGE)
            .rationale("需要“所有文件访问”权限来读取本地书籍，一次授权后无需逐本选择文件夹")
            .onGranted {
                LocalBookUriCache.clear()
                onGranted()
            }
            .onDenied { onDenied() }
            .request()
    }
}
