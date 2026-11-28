package io.legado.app.domain.model.settings

import kotlinx.serialization.Serializable

const val CLOUD_SETUP_MIN_PASSWORD_LENGTH = 12
const val CLOUD_SETUP_MAX_PASSWORD_LENGTH = 128

enum class CloudSetupImportResult {
    Imported, InvalidFile, PasswordOrDamage
}

/** All connection settings carried by the encrypted package. */
@Serializable
internal class CloudSetupProfile(
    val cloud: CloudStorageSettings,
    val webDav: WebDav? = null,
    val cloudManager: CloudManagerConnection? = null,
    val syncBookProgress: Boolean,
    val syncBookProgressPlus: Boolean,
    val autoCheckNewBackup: Boolean,
    val onlyLatestBackup: Boolean,
    val backupSyncMode: String,
) {
    @Serializable
    class WebDav(val url: String, val account: String, val password: String, val directory: String)

    fun validateContainers(validateContainer: (S3Container) -> S3Container) {
        val ids = cloud.containers.map { it.id }.toSet()
        require(ids.size == cloud.containers.size && ids.none { it.isBlank() })
        require(cloud.defaultContainerId == null || cloud.defaultContainerId in ids)
        require(cloud.cacheContainerId == null || cloud.cacheContainerId in ids)
        require(backupSyncMode in listOf("both", "local", "webdav"))
        cloud.containers.forEach {
            require(it.capacityMb in 0..Long.MAX_VALUE / S3Container.BYTES_PER_MB)
            validateContainer(it)
        }
    }

    fun applyTo(current: BackupSettings): BackupSettings {
        val incoming = cloud.containers.map { it.copy(usedBytes = 0, lastRefreshTime = 0) }
        val ids = incoming.mapTo(hashSetOf()) { it.id }
        return current.copy(
            cloud = cloud.copy(containers = incoming + current.cloud.containers.filterNot { it.id in ids }),
            webDavUrl = webDav?.url ?: current.webDavUrl,
            webDavAccount = webDav?.account ?: current.webDavAccount,
            webDavPassword = webDav?.password ?: current.webDavPassword,
            webDavDir = webDav?.directory ?: current.webDavDir,
            cloudManager = cloudManager ?: current.cloudManager,
            syncBookProgress = syncBookProgress,
            syncBookProgressPlus = syncBookProgress && syncBookProgressPlus,
            autoCheckNewBackup = autoCheckNewBackup,
            onlyLatestBackup = onlyLatestBackup,
            backupSyncMode = backupSyncMode,
        )
    }

    companion object {
        fun from(settings: BackupSettings): CloudSetupProfile {
            val cloud = settings.cloud
            val webDav = if (listOf(settings.webDavUrl, settings.webDavAccount, settings.webDavPassword).any { it.isNotBlank() }) {
                WebDav(settings.webDavUrl, settings.webDavAccount, settings.webDavPassword, settings.webDavDir)
            } else null
            return CloudSetupProfile(
                cloud = cloud.copy(
                    containers = cloud.containers.map { it.copy(usedBytes = 0, lastRefreshTime = 0) },
                    defaultContainerId = cloud.defaultContainer?.id,
                    cacheContainerId = cloud.cacheContainerId?.takeIf { id -> cloud.containers.any { it.id == id } },
                ),
                webDav = webDav,
                cloudManager = settings.cloudManager,
                syncBookProgress = settings.syncBookProgress,
                syncBookProgressPlus = settings.syncBookProgressPlus,
                autoCheckNewBackup = settings.autoCheckNewBackup,
                onlyLatestBackup = settings.onlyLatestBackup,
                backupSyncMode = settings.backupSyncMode,
            )
        }
    }
}
