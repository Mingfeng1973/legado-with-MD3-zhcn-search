package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BackupRestoreGateway

class BackupRestoreUseCase(
    private val gateway: BackupRestoreGateway,
) {
    suspend fun backup(
        path: String?,
        mode: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        gateway.backup(path, mode, onProgress)
    }

    suspend fun restoreLocal(
        uri: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        gateway.restoreLocal(uri, onProgress)
    }
}
