package io.legado.app.domain.gateway

import io.legado.app.domain.model.WebDavBackup

interface WebDavBackupGateway {
    val isJianGuoYun: Boolean

    suspend fun syncConfig()
    suspend fun test(): Boolean
    suspend fun backup(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> })
    suspend fun getBackupNames(): List<String>
    suspend fun getLatestBackup(): WebDavBackup?
    suspend fun restore(name: String, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> })
}
