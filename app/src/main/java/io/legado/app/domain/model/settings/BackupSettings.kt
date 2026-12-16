package io.legado.app.domain.model.settings

data class BackupSettings(
    val webDavUrl: String = "",
    val webDavAccount: String = "",
    val webDavPassword: String = "",
    val webDavDir: String = "legado",
    val webDavDeviceName: String = "",
    val syncBookProgress: Boolean = true,
    val syncBookProgressPlus: Boolean = false,
    val autoCheckNewBackup: Boolean = true,
    val onlyLatestBackup: Boolean = true,
    /** 备份时带上本地书/分组/系列封面；关闭可减小备份体积。 */
    val backupCovers: Boolean = true,
    val backupSyncMode: String = "both",
    val backupPath: String? = null,
)
