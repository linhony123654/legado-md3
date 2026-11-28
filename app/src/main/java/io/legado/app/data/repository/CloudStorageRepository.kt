package io.legado.app.data.repository

import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.domain.model.settings.S3Container
import io.legado.app.help.AppWebDav
import io.legado.app.lib.cloud.CloudStorageBackend
import io.legado.app.lib.cloud.CloudWriteCondition
import io.legado.app.lib.cloud.S3CloudStorageBackend
import io.legado.app.lib.cloud.S3Config
import io.legado.app.lib.cloud.WebDavCloudStorageBackend
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class CloudStorageRepository(private val settings: BackupSettingsGateway) {
    private val containerWrites = ConcurrentHashMap<String, Mutex>()

    private fun containerMutex(container: S3Container): Mutex =
        containerWrites.computeIfAbsent(container.id.ifBlank { "${container.endpoint}|${container.bucket}|${container.prefix}" }) {
            Mutex()
        }

    fun validateContainer(container: S3Container): S3Container {
        val address = S3Config.parseAddress(container.endpoint, container.bucket, container.region, container.pathStyle)
        return container.copy(
            endpoint = address.endpoint.toString().trimEnd('/'),
            bucket = address.bucket,
            region = address.region,
            pathStyle = address.pathStyle,
        ).also { S3Config(it) }
    }

    suspend fun test(container: S3Container) = S3CloudStorageBackend(container).test()

    suspend fun refreshUsage(container: S3Container) {
        containerMutex(container).withLock {
            val size = S3CloudStorageBackend(container).listObjects().sumOf { it.size }
            updateUsage(container, refreshed = true) { size }
        }
    }

    internal fun cacheBackend(config: BackupSettings): CloudStorageBackend? =
        when (config.cloud.type) {
            CloudStorageType.S3 -> config.cloud.cacheContainer?.let(::managedS3Backend)
            CloudStorageType.WEBDAV -> webDavBackend(config)
        }

    internal fun progressBackend(config: BackupSettings): CloudStorageBackend? =
        when (config.cloud.type) {
            CloudStorageType.S3 -> config.cloud.defaultContainer?.let(::managedS3Backend)
            CloudStorageType.WEBDAV -> webDavBackend(config)
        }

    internal fun legacyProgressBackend(config: BackupSettings): CloudStorageBackend {
        val root = AppWebDav.rootUrl(config)
            .replace("davs://", "https://").replace("dav://", "http://").toHttpUrlOrNull()
            ?: throw IOException("Invalid WebDAV URL")
        require(root.username.isEmpty() && root.password.isEmpty() && root.query == null && root.fragment == null) {
            "Invalid WebDAV URL"
        }
        return WebDavCloudStorageBackend(root, config.webDavAccount, config.webDavPassword, encodedPaths = true)
    }

    private fun managedS3Backend(container: S3Container): CloudStorageBackend {
        val backend = S3CloudStorageBackend(container)
        return object : CloudStorageBackend by backend {
            override suspend fun put(path: String, body: RequestBody, condition: CloudWriteCondition?) {
                putS3(container, path, body, condition)
            }

            override suspend fun delete(path: String) = containerMutex(container).withLock {
                val current = settings.currentSettings.cloud.containers.firstOrNull { it.matchesStorage(container) } ?: container
                val size = if (current.capacityBytes > 0L || current.usedBytes > 0L) {
                    backend.objectSize(path) ?: return@withLock
                } else 0L
                backend.delete(path)
                if (size > 0L) updateUsage(container) { it - size }
            }
        }
    }

    private fun webDavBackend(config: BackupSettings): CloudStorageBackend? {
        if (config.webDavAccount.isBlank() || config.webDavPassword.isBlank()) return null
        val raw = config.webDavUrl.trim().ifBlank { "https://dav.jianguoyun.com/dav/" }
            .replace("davs://", "https://").replace("dav://", "http://")
        val address = raw.toHttpUrlOrNull()
            ?: throw IOException("Invalid WebDAV URL")
        require(address.username.isEmpty() && address.password.isEmpty() && address.query == null && address.fragment == null) {
            "Invalid WebDAV URL"
        }
        val root = address.newBuilder().apply {
            config.webDavDir.trim().trim('/').split('/').filter(String::isNotEmpty).forEach {
                require(it != "." && it != "..") { "Invalid WebDAV directory" }
                addPathSegment(it)
            }
            addPathSegment("")
        }.build()
        return WebDavCloudStorageBackend(root, config.webDavAccount, config.webDavPassword)
    }

    internal suspend fun putS3(
        container: S3Container,
        path: String,
        body: RequestBody,
        condition: CloudWriteCondition? = null,
    ) = containerMutex(container).withLock {
        val backend = S3CloudStorageBackend(container)
        val current = settings.currentSettings.cloud.containers.firstOrNull { it.matchesStorage(container) } ?: container
        if (current.capacityBytes > 0L) {
            val previousSize = if (condition == CloudWriteCondition.Absent) 0 else backend.objectSize(path) ?: 0
            val delta = body.contentLength() - previousSize
            if (current.lastRefreshTime == 0L || !current.canFit(delta)) {
                val used = backend.listObjects().sumOf { it.size }
                updateUsage(container, refreshed = true) { used }
                if (!current.copy(usedBytes = used).canFit(delta)) {
                    throw S3ContainerFullException(current.name.ifBlank { current.bucket })
                }
            }
            backend.put(path, body, condition)
            updateUsage(container) { it + delta }
        } else {
            backend.put(path, body, condition)
            val contentLength = body.contentLength()
            if (contentLength > 0L) updateUsage(container) { it + contentLength }
        }
    }

    private suspend fun updateUsage(container: S3Container, refreshed: Boolean = false, change: (Long) -> Long) {
        val refreshedAt = System.currentTimeMillis()
        settings.update { current ->
            current.copy(cloud = current.cloud.copy(containers = current.cloud.containers.map {
                if (it.matchesStorage(container)) {
                    it.copy(
                        usedBytes = change(it.usedBytes).coerceAtLeast(0),
                        lastRefreshTime = if (refreshed) refreshedAt else it.lastRefreshTime,
                    )
                } else it
            }))
        }
    }

    private fun S3Container.matchesStorage(other: S3Container): Boolean =
        id == other.id && endpoint == other.endpoint && bucket == other.bucket &&
            prefix == other.prefix && pathStyle == other.pathStyle
}

internal class S3ContainerFullException(name: String) : IOException("S3 container is full: $name")
