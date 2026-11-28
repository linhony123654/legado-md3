package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BackupRestoreGateway

class BackupRestoreUseCase(
    private val gateway: BackupRestoreGateway,
) {
    suspend fun backup(path: String?, mode: String) {
        gateway.backup(path, mode)
    }

    suspend fun restoreLocal(uri: String) {
        gateway.restoreLocal(uri)
    }

    suspend fun createCloudSetupArchive(password: String): ByteArray =
        gateway.createCloudSetupArchive(password)

    suspend fun saveCloudSetupArchive(uri: String, archive: ByteArray) =
        gateway.saveCloudSetupArchive(uri, archive)

    suspend fun importCloudSetup(uri: String, password: String) =
        gateway.importCloudSetup(uri, password)
}
