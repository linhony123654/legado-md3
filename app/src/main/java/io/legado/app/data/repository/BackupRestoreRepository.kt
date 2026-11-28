package io.legado.app.data.repository

import androidx.core.net.toUri
import io.legado.app.domain.gateway.BackupRestoreGateway
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.settings.CloudSetupImportResult
import io.legado.app.domain.model.settings.CloudSetupProfile
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.CloudSetupArchive
import io.legado.app.help.storage.Restore
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.IOException
import javax.crypto.BadPaddingException

class BackupRestoreRepository(
    private val settings: BackupSettingsGateway,
    private val storage: CloudStorageRepository,
) : BackupRestoreGateway {

    override suspend fun backup(path: String?, mode: String) {
        withContext(IO) {
            Backup.backupLocked(appCtx, path, mode)
        }
    }

    override suspend fun restoreLocal(uri: String) {
        withContext(IO) {
            Restore.restore(appCtx, uri.toUri())
        }
    }

    override suspend fun createCloudSetupArchive(password: String): ByteArray = withContext(IO) {
        val profile = CloudSetupProfile.from(settings.currentSettings)
        profile.validateContainers(storage::validateContainer)
        CloudSetupArchive.encode(profile, password)
    }

    override suspend fun saveCloudSetupArchive(uri: String, archive: ByteArray) {
        withContext(IO) {
            val output = appCtx.contentResolver.openOutputStream(uri.toUri(), "wt")
                ?: throw IOException("Unable to open the destination")
            output.use { it.write(archive) }
        }
    }

    override suspend fun importCloudSetup(uri: String, password: String): CloudSetupImportResult =
        withContext(IO) {
            val profile = try {
                val input = appCtx.contentResolver.openInputStream(uri.toUri())
                    ?: throw IOException("Unable to open the cloud setup archive")
                input.use { CloudSetupArchive.decode(it, password) }
                    .also { it.validateContainers(storage::validateContainer) }
            } catch (_: BadPaddingException) {
                return@withContext CloudSetupImportResult.PasswordOrDamage
            } catch (_: IllegalArgumentException) {
                return@withContext CloudSetupImportResult.InvalidFile
            }
            settings.update { current -> profile.applyTo(current) }
            CloudSetupImportResult.Imported
        }
}
