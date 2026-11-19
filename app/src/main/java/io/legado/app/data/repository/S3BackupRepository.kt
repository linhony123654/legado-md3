package io.legado.app.data.repository

import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.S3BackupGateway
import io.legado.app.domain.model.CloudBackup
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.storage.BackupRestoreLock
import io.legado.app.help.storage.Restore
import io.legado.app.lib.cloud.S3CloudStorageBackend
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.utils.compress.CloudZipExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory

class S3BackupRepository(
    private val settings: BackupSettingsGateway,
    private val storage: CloudStorageRepository,
) : S3BackupGateway {
    override suspend fun listBackups(): List<CloudBackup> {
        val containers = settings.currentSettings.cloud.containers.filter { it.enabled }
        var failure: Exception? = null
        var successfulListings = 0
        val backups = containers.flatMap { container ->
            try {
                S3CloudStorageBackend(container).listObjects(prefix = "backup", directChildren = true)
                    .filter { isBackupName(it.key) }
                    .map { CloudBackup(it.key, it.lastModified, container.id, container.name.ifBlank { container.bucket }) }
                    .also { successfulListings++ }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = error
                emptyList()
            }
        }
        if (successfulListings == 0) failure?.let { throw it }
        return backups.sortedWith(compareByDescending<CloudBackup> { it.lastModify }.thenByDescending { it.name })
    }

    internal suspend fun upload(name: String, file: File) {
        require(file.length() <= CloudZipExtractor.MAX_ARCHIVE_BYTES) { "Backup archive exceeds the allowed size" }
        val config = settings.currentSettings.cloud
        val primary = config.defaultContainer ?: throw IOException("Configure an enabled S3 container first")
        val destinations = listOf(primary) + config.containers.filter {
            config.autoSwitch && it.enabled && it.id != primary.id && it.id != config.cacheContainerId
        }
        val body = file.asRequestBody("application/zip".toMediaType())
        var full: S3ContainerFullException? = null
        for (destination in destinations) {
            try {
                storage.putS3(destination, name, body)
                return
            } catch (error: S3ContainerFullException) {
                full = error
            }
        }
        throw checkNotNull(full)
    }

    override suspend fun restore(backup: CloudBackup) = withContext(IO) {
        require(isBackupName(backup.name)) { "Invalid backup name" }
        val container = settings.currentSettings.cloud.containers.firstOrNull { it.id == backup.containerId && it.enabled }
            ?: throw IOException("The S3 backup container is unavailable")
        val temp = createTempDirectory(appCtx.cacheDir.toPath(), "s3-restore-").toFile()
        try {
            val zip = File(temp, "backup.zip")
            val downloaded = S3CloudStorageBackend(container).read(backup.name) { input ->
                zip.outputStream().buffered().use { input.copyBoundedTo(it, CloudZipExtractor.MAX_ARCHIVE_BYTES) }
            }
            if (downloaded == null) throw IOException("The S3 backup file is missing")
            val data = File(temp, "data")
            CloudZipExtractor.extract(zip, data)
            if (data.listFiles()?.none { it.isFile && it.name in recognizedBackupFiles } != false) {
                throw IOException("The S3 archive contains no app backup data")
            }
            BackupRestoreLock.withLock {
                Restore.restoreUnzipped(data.absolutePath)
                LocalConfig.lastBackup = System.currentTimeMillis()
            }
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun isBackupName(name: String): Boolean =
        name.startsWith("backup") && name.endsWith(".zip", ignoreCase = true) &&
            '/' !in name && '\\' !in name

    private companion object {
        val recognizedBackupFiles = setOf("config.xml", "bookshelf.json", "bookSource.json")
    }
}
