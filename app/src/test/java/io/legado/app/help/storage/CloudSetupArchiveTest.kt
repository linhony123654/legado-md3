package io.legado.app.help.storage

import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.CloudManagerConnection
import io.legado.app.domain.model.settings.CloudSetupProfile
import io.legado.app.domain.model.settings.CloudStorageSettings
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.domain.model.settings.S3Container
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.BadPaddingException

class CloudSetupArchiveTest {
    private val password = "example fixture passphrase"
    private val backup = S3Container(
        id = "backup",
        bucket = "backup-bucket",
        endpoint = "https://s3.example.test",
        accessKey = "fixture-access",
        secretKey = "fixture-secret",
        prefix = "legado-config",
        sessionToken = "fixture-session",
        usedBytes = 100,
        lastRefreshTime = 42,
    )
    private val cache = backup.copy(id = "cache", bucket = "cache-bucket")
    private val source = BackupSettings(
        cloud = CloudStorageSettings(
            CloudStorageType.S3, listOf(backup, cache), backup.id, cache.id, autoSwitch = false,
        ),
        webDavUrl = "https://dav.example.test/dav",
        webDavAccount = "reader",
        webDavPassword = "fixture-webdav-secret",
        webDavDir = "reader",
        webDavDeviceName = "old-device",
        backupPath = "content://old-device/directory",
        cloudManager = CloudManagerConnection("https://manager.example.test/", "fixture-token"),
        syncBookProgressPlus = true,
        autoCheckNewBackup = false,
        onlyLatestBackup = false,
        backupSyncMode = "webdav",
    )

    @Test
    fun roundTripRestoresCloudCredentialsAndKeepsLocalSettings() {
        val archive = CloudSetupArchive.encode(CloudSetupProfile.from(source), password)
        val local = BackupSettings(backupPath = "content://new-device", webDavDeviceName = "new-device")
        val imported = CloudSetupArchive.decode(archive.inputStream(), password).applyTo(local)
        val expected = source.copy(
            backupPath = local.backupPath,
            webDavDeviceName = local.webDavDeviceName,
            cloud = source.cloud.copy(
                containers = source.cloud.containers.map { it.copy(usedBytes = 0, lastRefreshTime = 0) },
            ),
        )

        assertTrue(imported == expected)
        assertFalse("fixture-secret" in archive.toString(Charsets.ISO_8859_1))
        assertFalse("fixture-webdav-secret" in archive.toString(Charsets.ISO_8859_1))
    }

    @Test
    fun importingTwiceUpdatesByContainerId() {
        val unrelated = backup.copy(id = "other", bucket = "other-bucket")
        val previous = backup.copy(secretKey = "old-secret")
        val local = BackupSettings(cloud = CloudStorageSettings(containers = listOf(unrelated, previous)))
        val profile = CloudSetupProfile.from(source)

        val imported = profile.applyTo(local)

        assertEquals(listOf("backup", "cache", "other"), imported.cloud.containers.map { it.id })
        assertTrue(imported.cloud.defaultContainer?.secretKey == backup.secretKey)
        assertEquals(cache.id, imported.cloud.cacheContainer?.id)
        assertTrue(imported == profile.applyTo(imported))
    }

    @Test
    fun wrongPasswordAndModifiedBytesFailAuthentication() {
        val profile = CloudSetupProfile.from(source)
        val archive = CloudSetupArchive.encode(profile, password)
        assertFalse(archive.contentEquals(CloudSetupArchive.encode(profile, password)))
        assertTrue(runCatching {
            CloudSetupArchive.decode(archive.inputStream(), "wrong fixture passphrase")
        }.exceptionOrNull() is BadPaddingException)

        val modified = archive.copyOf()
        modified[modified.lastIndex] = (modified.last().toInt() xor 1).toByte()
        assertTrue(runCatching {
            CloudSetupArchive.decode(modified.inputStream(), password)
        }.exceptionOrNull() is BadPaddingException)
    }

    @Test
    fun rejectsOtherFilesAndAmbiguousContainerIds() {
        val ordinaryZip = "PK\u0003\u0004".encodeToByteArray()
        assertTrue(runCatching {
            CloudSetupArchive.decode(ordinaryZip.inputStream(), password)
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            val duplicate = source.copy(cloud = source.cloud.copy(containers = listOf(backup, backup)))
            CloudSetupProfile.from(duplicate).validateContainers { it }
        }.exceptionOrNull() is IllegalArgumentException)
    }
}
