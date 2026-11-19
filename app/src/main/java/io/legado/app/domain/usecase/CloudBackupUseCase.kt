package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.S3BackupGateway
import io.legado.app.domain.model.CloudBackup
import io.legado.app.domain.model.settings.CloudStorageType

class CloudBackupUseCase(
    private val settings: BackupSettingsGateway,
    private val webDav: WebDavBackupUseCase,
    private val s3: S3BackupGateway,
) {
    private val usesS3 get() = settings.currentSettings.cloud.type == CloudStorageType.S3

    suspend fun refreshConfig() {
        if (!usesS3) webDav.refreshConfig()
    }

    suspend fun getBackups(): List<CloudBackup> =
        if (usesS3) s3.listBackups() else webDav.getBackupNames().map { CloudBackup(it) }

    suspend fun getLatestBackup(): CloudBackup? =
        if (usesS3) s3.listBackups().maxByOrNull(CloudBackup::lastModify)
        else webDav.getLatestBackup()?.let { CloudBackup(it.name, it.lastModify) }

    suspend fun restore(backup: CloudBackup) {
        if (backup.containerId == null) webDav.restore(backup.name) else s3.restore(backup)
    }
}
