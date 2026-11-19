package io.legado.app.domain.gateway

import io.legado.app.domain.model.CloudBackup

interface S3BackupGateway {
    suspend fun listBackups(): List<CloudBackup>
    suspend fun restore(backup: CloudBackup)
}
