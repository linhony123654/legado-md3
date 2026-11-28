package io.legado.app.domain.gateway

import io.legado.app.domain.model.settings.CloudSetupImportResult

interface BackupRestoreGateway {
    suspend fun backup(path: String?, mode: String)
    suspend fun restoreLocal(uri: String)
    suspend fun createCloudSetupArchive(password: String): ByteArray
    suspend fun saveCloudSetupArchive(uri: String, archive: ByteArray)
    suspend fun importCloudSetup(uri: String, password: String): CloudSetupImportResult
}
