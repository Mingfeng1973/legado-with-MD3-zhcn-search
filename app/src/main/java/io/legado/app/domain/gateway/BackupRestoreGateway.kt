package io.legado.app.domain.gateway

interface BackupRestoreGateway {
    suspend fun backup(
        path: String?,
        mode: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    )
    suspend fun restoreLocal(
        uri: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    )
}
