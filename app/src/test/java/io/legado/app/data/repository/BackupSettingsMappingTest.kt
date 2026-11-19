package io.legado.app.data.repository

import androidx.datastore.preferences.core.Preferences
import io.legado.app.constant.PreferKey
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.CloudStorageSettings
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.domain.model.settings.S3Container
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupSettingsMappingTest {

    @Test
    fun s3ContainersAndSelectionsRoundTripWithoutChangingWebDavSettings() {
        val primary = S3Container(id = "primary", bucket = "backups", secretKey = "test-secret")
        val cache = S3Container(id = "cache", bucket = "chapters", sessionToken = "test-token")
        val expected = BackupSettings(
            webDavAccount = "webdav",
            cloud = CloudStorageSettings(
                type = CloudStorageType.S3,
                containers = listOf(primary, cache),
                defaultContainerId = primary.id,
                cacheContainerId = cache.id,
                autoSwitch = false,
            ),
        )
        val restored = expected.toPrefMap().toTestPreferences().toBackupSettings()
        assertEquals(expected, restored)
        assertEquals(primary, restored.cloud.defaultContainer)
        assertEquals(cache, restored.cloud.cacheContainer)
        assertEquals(CloudStorageType.WEBDAV, emptyMap<String, Any?>().toTestPreferences().toBackupSettings().cloud.type)
    }

    @Test
    fun `备份设置各字段写读映射往返恒等且可识别布尔键交换`() {
        val base = BackupSettings(
            webDavUrl = "https://backup.example.test/dav",
            webDavAccount = "backup-account",
            webDavPassword = "backup-password",
            webDavDir = "backup-directory",
            webDavDeviceName = "backup-device",
            backupSyncMode = "local",
            backupPath = "content://backup/path",
        )
        val samples = listOf(
            base,
            base.copy(syncBookProgress = false),
            base.copy(syncBookProgressPlus = true),
            base.copy(autoCheckNewBackup = false),
            base.copy(onlyLatestBackup = false),
        )

        samples.forEach { expected ->
            assertEquals(expected, expected.toPrefMap().toTestPreferences().toBackupSettings())
        }
    }

    @Test
    fun `copy 同时变更多字段只产生对应差量并支持删除 nullable 键`() {
        val current = BackupSettings(
            webDavAccount = "old-account",
            webDavPassword = "old-password",
            syncBookProgress = true,
            syncBookProgressPlus = true,
            backupPath = "content://old/path",
        )

        val diff = captureAtomicUpdateValues(
            current = current,
            read = Preferences::toBackupSettings,
            toPrefMap = BackupSettings::toPrefMap,
            transform = {
                it.copy(
                    webDavAccount = "new-account",
                    webDavPassword = "new-password",
                    syncBookProgress = false,
                    syncBookProgressPlus = false,
                    backupPath = null,
                )
            },
        )

        assertEquals(
            mapOf(
                PreferKey.webDavAccount to "new-account",
                PreferKey.webDavPassword to "new-password",
                PreferKey.syncBookProgress to false,
                PreferKey.syncBookProgressPlus to false,
                PreferKey.backupPath to null,
            ),
            diff,
        )
    }
}
