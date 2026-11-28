package io.legado.app.domain.model.settings

import kotlinx.serialization.Serializable

enum class CloudStorageType {
    WEBDAV, S3;

    companion object {
        fun fromStoredValue(value: String?): CloudStorageType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: WEBDAV
    }
}

@Serializable
data class S3Container(
    val id: String = "",
    val name: String = "",
    val endpoint: String = "",
    val bucket: String = "",
    val prefix: String = "legado",
    val region: String = "",
    val accessKey: String = "",
    val secretKey: String = "",
    val sessionToken: String? = null,
    val pathStyle: Boolean = true,
    val capacityMb: Long = 5 * 1024L,
    val usedBytes: Long = 0,
    val lastRefreshTime: Long = 0,
    val enabled: Boolean = true,
) {
    val capacityBytes: Long
        get() = capacityMb.coerceIn(0, Long.MAX_VALUE / BYTES_PER_MB) * BYTES_PER_MB

    val isFull: Boolean get() = capacityBytes > 0 && usedBytes >= capacityBytes

    fun canFit(additionalBytes: Long): Boolean =
        additionalBytes <= 0 || capacityBytes == 0L || additionalBytes <= capacityBytes - usedBytes

    override fun toString(): String = "S3Container(id=$id, name=$name, enabled=$enabled)"

    companion object {
        const val BYTES_PER_MB = 1024L * 1024
    }
}

@Serializable
data class CloudStorageSettings(
    val type: CloudStorageType = CloudStorageType.WEBDAV,
    val containers: List<S3Container> = emptyList(),
    val defaultContainerId: String? = null,
    val cacheContainerId: String? = null,
    val autoSwitch: Boolean = true,
    val allowWeakWebDavEtag: Boolean = false,
) {
    val defaultContainer: S3Container?
        get() = containers.firstOrNull { it.enabled && it.id == defaultContainerId }
            ?: containers.firstOrNull { it.enabled }

    val cacheContainer: S3Container?
        get() = if (cacheContainerId == null) defaultContainer
        else containers.firstOrNull { it.enabled && it.id == cacheContainerId }
}
