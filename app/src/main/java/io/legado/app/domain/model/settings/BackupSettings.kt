package io.legado.app.domain.model.settings

import kotlinx.serialization.Serializable

data class BackupSettings(
    val webDavUrl: String = "",
    val webDavAccount: String = "",
    val webDavPassword: String = "",
    val webDavDir: String = "legado",
    val webDavDeviceName: String = "",
    val syncBookProgress: Boolean = true,
    val syncBookProgressPlus: Boolean = false,
    val autoCheckNewBackup: Boolean = true,
    val onlyLatestBackup: Boolean = true,
    val backupSyncMode: String = "both",
    val backupPath: String? = null,
    val cloud: CloudStorageSettings = CloudStorageSettings(),
    val cloudManager: CloudManagerConnection? = null,
)

@Serializable
data class CloudManagerConnection(val url: String, val token: String) {
    override fun toString(): String = "CloudManagerConnection(url=$url)"
}
