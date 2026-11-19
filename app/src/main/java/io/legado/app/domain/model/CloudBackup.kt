package io.legado.app.domain.model

data class CloudBackup(
    val name: String,
    val lastModify: Long = 0,
    val containerId: String? = null,
    val containerName: String? = null,
)
