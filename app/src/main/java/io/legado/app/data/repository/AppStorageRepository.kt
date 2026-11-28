package io.legado.app.data.repository

import android.app.Application
import android.content.Intent
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import coil3.SingletonImageLoader
import com.bumptech.glide.Glide
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.help.book.BookHelp
import io.legado.app.help.coil.MangaPreviewCache
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.okHttpClientManga
import io.legado.app.utils.RealPathUtil
import io.legado.app.utils.externalFiles
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal enum class AppStorageArea(val isCache: Boolean) {
    ReadingCache(true),
    NetworkCache(true),
    TemporaryFiles(true),
    Translations(false),
    LibraryAndFiles(false),
    DatabaseAndSettings(false),
}

internal data class AppStorageUsage(
    val sizes: ImmutableMap<AppStorageArea, Long>,
    val appDirectory: String,
    val bookFolder: String?,
    val bookFolderUri: String?,
    val incomplete: Boolean,
) {
    val totalBytes: Long get() = sizes.values.sum()
    val cacheBytes: Long get() = sizes.entries.sumOf { (area, bytes) -> if (area.isCache) bytes else 0L }
}

internal class AppStorageRepository(
    private val application: Application,
    private val settings: OtherSettingsGateway,
) {
    suspend fun inspect(): AppStorageUsage = withContext(IO) {
        val bookUri = settings.currentSettings.defaultBookTreeUri
        val bookFolder = bookUri?.toUri()?.let { uri ->
            if (uri.scheme == "content") RealPathUtil.getTreePath(uri) ?: uri.toString()
            else uri.path ?: uri.toString()
        }
        val root = application.dataDir.canonicalFile.toPath()
        val external = application.externalFiles.canonicalFile.toPath()
        val cache = application.cacheDir.canonicalFile.toPath()
        val externalCache = application.externalCacheDir?.canonicalFile?.toPath()
        val chapters = File(BookHelp.cachePath).canonicalFile.toPath()
        val roots = listOfNotNull(root, external, externalCache).distinct()
        val network = listOf(
            "http_cache",
            "manga_cache",
            "manga_previews",
            "image_manager_disk_cache",
            "image_cache",
        ).map { cache.resolve(it) }
        val appSettings = listOf("databases", "shared_prefs", "files/datastore").map { root.resolve(it) }
        val (sizes, incomplete) = inspectAppStorage(
            roots, chapters, network, listOfNotNull(cache, externalCache, root.resolve("code_cache")), appSettings,
        )
        AppStorageUsage(
            sizes = sizes.toImmutableMap(),
            appDirectory = application.filesDir.absolutePath,
            bookFolder = bookFolder,
            bookFolderUri = bookUri,
            incomplete = incomplete,
        )
    }

    suspend fun clearNetworkCaches() = withContext(IO) {
        okHttpClient.cache?.evictAll()
        okHttpClientManga.cache?.evictAll()
        MangaPreviewCache.clear()
        runCatching { Glide.get(application).clearDiskCache() }
        runCatching { SingletonImageLoader.get(application).diskCache?.clear() }
    }

    suspend fun setBookFolder(value: String?) = withContext(IO) {
        val path = if (value == null) {
            val books = File(application.externalFiles, "books")
            check(books.mkdirs() || books.isDirectory)
            books.toURI().toString()
        } else {
            val uri = value.toUri()
            require(uri.scheme == "content" && DocumentFile.fromTreeUri(application, uri)?.canWrite() == true)
            application.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            value
        }
        settings.update { it.copy(defaultBookTreeUri = path) }
    }
}

internal suspend fun inspectAppStorage(
    roots: List<Path>,
    chapters: Path,
    network: List<Path>,
    temporary: List<Path>,
    appSettings: List<Path>,
): Pair<Map<AppStorageArea, Long>, Boolean> {
    val context = currentCoroutineContext()
    val sizes = AppStorageArea.entries.associateWith { 0L }.toMutableMap()
    var incomplete = false
    val rootsToScan = roots.distinct().filter { root ->
        roots.none { other -> root != other && root.startsWith(other) }
    }
    for (root in rootsToScan) {
        if (!Files.exists(root)) continue
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                if (attrs.isRegularFile) {
                    val area = when {
                        file.startsWith(chapters) -> if (translationFile.matches(file.fileName.toString())) {
                            AppStorageArea.Translations
                        } else {
                            AppStorageArea.ReadingCache
                        }
                        network.any(file::startsWith) -> AppStorageArea.NetworkCache
                        temporary.any(file::startsWith) -> AppStorageArea.TemporaryFiles
                        appSettings.any(file::startsWith) -> AppStorageArea.DatabaseAndSettings
                        else -> AppStorageArea.LibraryAndFiles
                    }
                    sizes[area] = sizes.getValue(area) + attrs.size()
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                context.ensureActive()
                if (exc !is NoSuchFileException) incomplete = true
                return FileVisitResult.CONTINUE
            }
        })
    }
    return sizes to incomplete
}

private val translationFile = Regex("""\p{Nd}+-[0-9a-fA-F]{16}\.[^.]+\.(?:nb|chunks\.jsonl)""")
