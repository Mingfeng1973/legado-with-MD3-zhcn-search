package io.legado.app.data.repository

import androidx.core.net.toUri
import io.legado.app.domain.gateway.BackupRestoreGateway
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.Restore
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class BackupRestoreRepository : BackupRestoreGateway {

    override suspend fun backup(
        path: String?,
        mode: String,
        onProgress: (done: Int, total: Int) -> Unit,
    ) {
        withContext(IO) {
            Backup.backupLocked(appCtx, path, mode, onProgress)
        }
    }

    override suspend fun restoreLocal(
        uri: String,
        onProgress: (done: Int, total: Int) -> Unit,
    ) {
        withContext(IO) {
            Restore.restore(appCtx, uri.toUri(), onProgress)
        }
    }
}
