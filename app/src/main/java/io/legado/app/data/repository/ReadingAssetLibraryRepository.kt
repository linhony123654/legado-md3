package io.legado.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import io.legado.app.data.dao.HighlightRuleDao
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.ReadingAssetKind
import io.legado.app.help.FontFolderRead
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.help.scanFontFiles
import io.legado.app.help.storage.MaxReadingAssetBytes
import io.legado.app.help.storage.ReadingAssetDirectory
import io.legado.app.help.storage.acceptsAssetName
import io.legado.app.help.storage.installReadingAsset
import io.legado.app.help.storage.readingAssetFileLock
import io.legado.app.lib.cloud.S3CloudStorageBackend
import io.legado.app.utils.FileUtils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal data class LocalReadingAsset(
    val path: String,
    val name: String,
    val size: Long,
    val managed: Boolean,
)

internal data class AssetCloudContainer(val id: String, val name: String, val path: String)

internal data class AssetCloudEntry(
    val key: String,
    val name: String,
    val size: Long,
    val isDirectory: Boolean,
)

internal class ReadingAssetInUseException : IOException()

internal class ReadingAssetLibraryRepository(
    private val context: Context,
    private val backupSettings: BackupSettingsGateway,
    private val readSettings: ReadSettingsGateway,
    private val themeSettings: ThemeSettingsGateway,
    private val styles: ReadStyleGateway,
    private val highlightRules: HighlightRuleDao,
) {
    suspend fun listLocal(kind: ReadingAssetKind): List<LocalReadingAsset> = withContext(IO) {
        val managed = ReadingAssetDirectory.entries.filter { it.kind == kind }.flatMap { directory ->
            directory.list(directory.localFolder(context)).map {
                LocalReadingAsset(it.absolutePath, it.name, it.length(), managed = true)
            }
        }
        val customFolder = readSettings.currentSettings.fontFolder.takeIf(String::isNotBlank)
        val external = if (kind == ReadingAssetKind.Font && customFolder != null) {
            val folder = scanFontFiles(context, Uri.parse(customFolder)).folder as? FontFolderRead.Loaded
            folder?.fonts.orEmpty().map {
                val path = if (it.uri.scheme == "file") it.uri.path ?: it.uri.toString() else it.uri.toString()
                LocalReadingAsset(path, it.name, it.size, managed = false)
            }
        } else emptyList()
        (managed + external).distinctBy { it.path }.sortedBy { it.name.lowercase() }
    }

    suspend fun importLocal(kind: ReadingAssetKind, uriString: String): String = withContext(IO) {
        val uri = Uri.parse(uriString)
        val filename = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()
        val extension = if (kind == ReadingAssetKind.Image && '.' !in filename) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(context.contentResolver.getType(uri))
        } else null
        val name = extension?.let { "${filename.ifBlank { "image" }}.$it" } ?: filename
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")
        input.use {
            installReadingAsset(it, importDirectory(kind), kind, name).absolutePath
        }
    }

    fun cloudContainers(): List<AssetCloudContainer> =
        backupSettings.currentSettings.cloud.containers.filter { it.enabled }.map {
            AssetCloudContainer(it.id, it.name.ifBlank { it.bucket }, it.prefix.trim('/'))
        }

    suspend fun listCloud(kind: ReadingAssetKind, containerId: String, prefix: String): List<AssetCloudEntry> =
        cloud(containerId).listObjects(prefix, directChildren = true)
            .filterNot { it.key == prefix }
            .mapNotNull { item ->
                val name = item.key.trimEnd('/').substringAfterLast('/')
                if (!item.isDirectory && !kind.acceptsAssetName(name)) return@mapNotNull null
                AssetCloudEntry(item.key, name, item.size, item.isDirectory)
            }
            .sortedWith(compareByDescending<AssetCloudEntry> { it.isDirectory }.thenBy { it.name.lowercase() })

    suspend fun importCloud(kind: ReadingAssetKind, containerId: String, item: AssetCloudEntry): String {
        require(!item.isDirectory && kind.acceptsAssetName(item.name))
        if (item.size > MaxReadingAssetBytes) throw IOException("Cloud file exceeds the allowed size")
        return cloud(containerId).read(item.key) {
            installReadingAsset(it, importDirectory(kind), kind, item.name).absolutePath
        }?.contents ?: throw IOException("Cloud file no longer exists")
    }

    suspend fun deleteLocal(kind: ReadingAssetKind, path: String) = withContext(IO) {
        readingAssetFileLock.withLock {
            val file = File(path).canonicalFile
            val managed = ReadingAssetDirectory.entries.any { directory ->
                directory.kind == kind && file.parentFile == directory.localFolder(context).canonicalFile
            }
            require(managed && kind.acceptsAssetName(file.name))
            if (isInUse(kind, file)) throw ReadingAssetInUseException()
            if (file.exists() && !file.delete()) throw IOException("Could not delete asset")
        }
    }

    private fun importDirectory(kind: ReadingAssetKind): File =
        (if (kind == ReadingAssetKind.Image) ReadingAssetDirectory.Backgrounds
        else ReadingAssetDirectory.ReaderFonts).localFolder(context)

    private fun cloud(containerId: String): S3CloudStorageBackend {
        val container = backupSettings.currentSettings.cloud.containers.firstOrNull {
            it.enabled && it.id == containerId
        } ?: throw IOException("S3 container no longer available")
        return S3CloudStorageBackend(container)
    }

    private fun isInUse(kind: ReadingAssetKind, file: File): Boolean {
        val rules = highlightRules.getAll()
        val theme = themeSettings.currentSettings
        val paths = when (kind) {
            ReadingAssetKind.Image -> styles.allBackgroundImagePaths()
                .mapNotNull { ReadStyleResolver.backgroundPath(2, it) } + rules.mapNotNull { it.bgImage } + listOfNotNull(
                theme.backgroundImageLight, theme.backgroundImageDark,
                theme.largeContainerBackgroundImageLight, theme.largeContainerBackgroundImageDark,
                theme.itemBackgroundImageLight, theme.itemBackgroundImageDark,
            )
            ReadingAssetKind.Font -> styles.allFontPaths() + rules.mapNotNull { it.fontPath } + listOfNotNull(theme.appFontPath)
        }
        return paths.any { path ->
            val uri = Uri.parse(path)
            val localPath = if (uri.scheme == "file") uri.path.orEmpty() else path
            FileUtils.resolveAssetFile(localPath)?.canonicalFile == file
        }
    }
}
