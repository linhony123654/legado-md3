package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.PrivateAccessGateway
import io.legado.app.domain.gateway.PrivateContentGateway
import io.legado.app.domain.model.CloudCachedBook
import io.legado.app.domain.model.CloudCachedChapter
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.lib.cloud.CloudHttpException
import io.legado.app.lib.cloud.CloudRead
import io.legado.app.lib.cloud.CloudStorageBackend
import io.legado.app.lib.cloud.CloudWriteCondition
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.compress.CloudZipExtractor
import io.legado.app.utils.normalizeFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.io.path.createTempDirectory

class BookCacheCloudRepository(
    private val database: AppDatabase,
    private val settings: BackupSettingsGateway,
    private val storage: CloudStorageRepository,
    private val privacy: PrivateContentGateway,
    private val access: PrivateAccessGateway,
) {
    private val transfers = Mutex()

    val configuration = settings.settings.map { config ->
        if (config.cloud.type == CloudStorageType.S3) {
            val container = config.cloud.cacheContainer
            container?.copy(usedBytes = 0, lastRefreshTime = 0, capacityMb = 0, name = "")
        } else {
            if (config.webDavAccount.isBlank() || config.webDavPassword.isBlank()) null
            else listOf(config.webDavUrl, config.webDavDir, config.webDavAccount, config.webDavPassword)
        }
    }.distinctUntilChanged().map { it != null }

    suspend fun list(): List<CloudCachedBook> = withContext(IO) {
        val backend = storage.cacheBackend(settings.currentSettings) ?: return@withContext emptyList()
        index(backend)?.contents?.items.orEmpty()
            .filter { it.mode == "BOOK" && it.bookUrl.isNotBlank() && it.name.isNotBlank() && it.cachedChapterCount > 0 }
            .sortedByDescending { it.updatedAt }
            .distinctBy { it.bookUrl }
    }

    suspend fun chapters(book: CloudCachedBook): List<CloudCachedChapter> = withContext(IO) {
        checkBookAccess(book.bookUrl)
        val backend = requireBackend()
        val manifest = book.manifestFileName?.let { name ->
            backend.read(objectPath(name)) {
                chapterCacheJson.decodeFromString<ChapterCacheManifest>(it.readUtf8(ChapterCacheArchive.MAX_MANIFEST_BYTES))
                    .also { manifest -> manifest.checkIdentity(book) }
            }?.contents
        } ?: withStaging { temp -> downloadArchive(backend, book, temp).manifest }
        manifest.chapters.filterNot { it.isVolume }.sortedBy { it.index }.map { it.summary() }
    }

    suspend fun upload(bookUrl: String) = withContext(IO) {
        transfers.withLock {
            checkBookAccess(bookUrl)
            val backend = requireBackend()
            val book = database.bookDao.getBook(bookUrl) ?: throw IOException("The book is no longer available")
            require(book.supportsChapterCloudCache()) { "This book does not support chapter cache sync" }
            val chapters = database.bookChapterDao.getChapterList(bookUrl)
            if (chapters.isEmpty()) throw IOException("This book has no chapter list")
            withStaging { temp ->
                val allowWeakEtag = allowWeakWebDavEtag()
                val before = index(backend)
                conditionFor(before, allowWeakEtag)
                val previous = entryFor(before, book)
                val oldArchive = previous?.let { downloadArchive(backend, it, temp) }
                val zip = File(temp, "upload.zip")
                val manifest = ChapterCacheArchive.pack(book, chapters, oldArchive, zip)
                if (zip.length() > CloudZipExtractor.MAX_ARCHIVE_BYTES) throw IOException("Cache package is too large")
                val fileName = "md3-cache-${UUID.randomUUID()}.zip"
                val entry = book.toCloudCache(manifest, fileName)
                val manifestName = checkNotNull(entry.manifestFileName)
                try {
                    val createCondition = if (allowWeakEtag) null else CloudWriteCondition.Absent
                    backend.put(objectPath(fileName), zip.asRequestBody(ZIP), createCondition)
                    backend.put(
                        objectPath(manifestName),
                        chapterCacheJson.encodeToString(manifest).toRequestBody(JSON),
                        createCondition,
                    )
                    publish(backend, entry, previous, before, allowWeakEtag)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IOException) {
                    // The index write may have succeeded even if the response was lost.
                    if (!reconcileUpload(backend, entry, error)) throw error
                }
                if (previous != null) prunePreviousPackage(backend, previous)
            }
        }
    }

    suspend fun download(expected: CloudCachedBook) = withContext(IO) {
        transfers.withLock {
            checkBookAccess(expected.bookUrl)
            val backend = requireBackend()
            val current = index(backend)?.contents?.items?.filter { it.matchesSource(expected.bookUrl, expected.origin) }
                ?.maxByOrNull { it.updatedAt } ?: throw IOException("The cloud cache is no longer available")
            withStaging { temp ->
                val archive = downloadArchive(backend, current, temp)
                val existing = database.bookDao.getBook(current.bookUrl)
                if (existing != null) {
                    require(existing.supportsChapterCloudCache() && current.matchesSource(existing.bookUrl, existing.origin)) {
                        "The local book uses a different source"
                    }
                }
                val book = existing ?: archive.manifest.book()
                val remoteChapters = archive.manifest.chapters.associateBy { it.url }
                val localChapters = database.bookChapterDao.getChapterList(book.bookUrl)
                val localUrls = localChapters.mapTo(hashSetOf()) { it.url }
                val localIndices = localChapters.mapTo(hashSetOf()) { it.index }
                val missingChapters = if (localChapters.isEmpty()) {
                    remoteChapters.values.sortedBy { it.index }.map { it.chapter(book.bookUrl) }
                } else {
                    remoteChapters.values.sortedBy { it.index }
                        .filter { it.url !in localUrls && it.index !in localIndices }
                        .map { it.chapter(book.bookUrl) }
                }
                val chapters = if (localChapters.isEmpty()) missingChapters else localChapters + missingChapters
                val cacheDirectory = File(BookHelp.cachePath, book.getFolderName())
                var matched = 0
                val images = linkedMapOf<String, File>()
                collectImages(File(archive.directory, "images"), images)
                for (target in chapters) {
                    val remote = remoteChapters[target.url]?.takeIf { it.cached && !it.isVolume } ?: continue
                    val file = archive.content(remote) ?: continue
                    matched++
                    if (findChapterFile(cacheDirectory, target, "nb") == null &&
                        copyCacheFileIfMissing(file, BookHelp.getChapterContentFile(book, target))
                    ) {
                        ContentProcessor.invalidateSemanticContent(book.bookUrl, target.index)
                    }
                    val font = findChapterFile(archive.directory, remote.chapter(current.bookUrl), "ttf")
                    if (font != null && findChapterFile(cacheDirectory, target, "ttf") == null) {
                        copyCacheFileIfMissing(font, BookHelp.getChapterContentFile(book, target, "ttf"))
                    }
                    collectImages(File(file.parentFile, "images"), images)
                }
                if (matched == 0) throw IOException("The cloud package has no matching cached chapters")
                for ((name, file) in images) copyCacheFileIfMissing(file, File(cacheDirectory, "images/$name"))
                if (missingChapters.isNotEmpty()) {
                    database.withTransaction {
                        val latestBook = database.bookDao.getBook(book.bookUrl)
                        if (latestBook == null) database.bookDao.insert(book)
                        if (latestBook == null || latestBook.origin == book.origin) {
                            if (localChapters.isEmpty()) {
                                if (database.bookChapterDao.getChapterCount(book.bookUrl) == 0) {
                                    database.bookChapterDao.insert(*missingChapters.toTypedArray())
                                }
                            } else {
                                val currentChapters = database.bookChapterDao.getChapterList(book.bookUrl)
                                val currentUrls = currentChapters.mapTo(hashSetOf()) { it.url }
                                val currentIndices = currentChapters.mapTo(hashSetOf()) { it.index }
                                val toInsert = missingChapters.filter {
                                    it.url !in currentUrls && it.index !in currentIndices
                                }
                                if (toInsert.isNotEmpty()) {
                                    database.bookChapterDao.insert(*toInsert.toTypedArray())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun checkBookAccess(bookUrl: String) {
        if (!access.settings.first().verifyOnOpenBook) return
        val facts = privacy.factsOf(bookUrl)
        if (facts.isPrivate && !access.state.first().isTargetGranted(bookUrl, facts.groupMask)) {
            throw IOException("Unlock this book before syncing its chapter cache")
        }
    }

    private fun requireBackend(): CloudStorageBackend =
        storage.cacheBackend(settings.currentSettings) ?: throw IOException("Configure cloud storage first")

    private fun entryFor(index: CloudRead<ChapterCacheIndex>?, book: Book): CloudCachedBook? =
        index?.contents?.items.orEmpty()
            .filter { it.matchesSource(book.bookUrl, book.origin) }
            .maxByOrNull { it.updatedAt }

    private suspend fun index(backend: CloudStorageBackend): CloudRead<ChapterCacheIndex>? =
        backend.read(INDEX) {
            chapterCacheJson.decodeFromString<ChapterCacheIndex>(it.readUtf8(MAX_INDEX_BYTES))
                .also { index -> require(index.version == 1) { "Unsupported cloud cache index version" } }
        }

    private suspend fun publish(
        backend: CloudStorageBackend,
        value: CloudCachedBook,
        previous: CloudCachedBook?,
        initial: CloudRead<ChapterCacheIndex>?,
        allowWeakEtag: Boolean,
    ) {
        var base = initial
        var unconditionalFallback = false
        repeat(5) {
            val items = base?.contents?.items.orEmpty()
            val current = items.filter { it.matchesSource(value.bookUrl, value.origin) }.maxByOrNull { it.updatedAt }
            if (current?.zipFileName == value.zipFileName) return
            if (current != previous) throw IOException("This book changed in the cloud. Refresh and upload again.")
            val condition = if (unconditionalFallback && allowWeakEtag) null else conditionFor(base, allowWeakEtag)
            val merged = items.filterNot { it.matchesSource(value.bookUrl, value.origin) } + value
            val body = chapterCacheJson.encodeToString(ChapterCacheIndex(items = merged)).toByteArray()
            if (body.size > MAX_INDEX_BYTES) throw IOException("Cloud cache index is too large")
            try {
                backend.put(INDEX, body.toRequestBody(JSON), condition)
                return
            } catch (error: CloudHttpException) {
                if (allowWeakEtag && condition != null && error.status in setOf(405, 428, 501)) {
                    unconditionalFallback = true
                    base = index(backend)
                    return@repeat
                }
                if (error.status != 412 && error.status != 409) throw error
                base = index(backend)
            }
        }
        throw IOException("Cloud cache index changed repeatedly. Retry the upload.")
    }

    private fun allowWeakWebDavEtag(): Boolean {
        val cloud = settings.currentSettings.cloud
        return cloud.type == CloudStorageType.WEBDAV && cloud.allowWeakWebDavEtag
    }

    private fun conditionFor(index: CloudRead<ChapterCacheIndex>?, allowWeakEtag: Boolean): CloudWriteCondition? {
        if (index == null) return CloudWriteCondition.Absent
        val etag = index.etag?.takeIf { it.startsWith('"') && it.endsWith('"') }
        if (etag != null) return CloudWriteCondition.Matches(etag)
        if (allowWeakEtag) return null
        throw IOException("Cloud storage did not supply a strong ETag for the cache index")
    }

    private suspend fun reconcileUpload(
        backend: CloudStorageBackend,
        entry: CloudCachedBook,
        error: IOException,
    ): Boolean {
        try {
            if (index(backend)?.contents?.items.orEmpty().any { it.zipFileName == entry.zipFileName }) return true
            if (error is CloudHttpException || error is S3ContainerFullException) {
                prunePreviousPackage(backend, entry)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (verificationError: Exception) {
            error.addSuppressed(verificationError)
        }
        return false
    }

    private suspend fun downloadArchive(
        backend: CloudStorageBackend,
        book: CloudCachedBook,
        temp: File,
    ): ChapterCacheArchive {
        val zip = File(temp, "download.zip")
        val rawName = book.zipFileName.trimEnd('/')
        require(isObjectName(rawName)) { "Invalid cloud cache file name" }
        val withZip = if (rawName.endsWith(".zip", ignoreCase = true)) rawName else "$rawName.zip"
        val legacyName = UrlUtil.replaceReservedChar(rawName.removeSuffix(".zip").normalizeFileName()) + ".zip"
        for (name in linkedSetOf(withZip, rawName, legacyName)) {
            val result = backend.read(objectPath(name)) { input ->
                zip.outputStream().buffered().use { input.copyBoundedTo(it, CloudZipExtractor.MAX_ARCHIVE_BYTES) }
            }
            if (result != null) return ChapterCacheArchive.unpack(zip, File(temp, "payload"), book)
        }
        throw IOException("The cloud cache package is missing")
    }

    private suspend fun prunePreviousPackage(backend: CloudStorageBackend, previous: CloudCachedBook) {
        if (!generatedPackageName.matches(previous.zipFileName)) return
        try {
            backend.delete(objectPath(previous.zipFileName))
            if (previous.manifestFileName == previous.zipFileName + ".manifest.json") {
                backend.delete(objectPath(previous.manifestFileName))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            // Publication already succeeded. A provider may disallow object deletion.
        }
    }

    private suspend fun <T> withStaging(block: suspend (File) -> T): T {
        val directory = createTempDirectory(appCtx.cacheDir.toPath(), "cloud-chapters-").toFile()
        try {
            return block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun Book.toCloudCache(manifest: ChapterCacheManifest, fileName: String): CloudCachedBook {
        val separator = "\u001F"
        val source = listOf(origin.ifBlank { originName }, bookUrl).joinToString(separator)
        return CloudCachedBook(
            cacheKey = "BOOK$separator$source",
            groupKey = listOf("BOOK", name.trim(), getRealAuthor().trim()).joinToString(separator),
            sourceKey = source, bookUrl = bookUrl, origin = origin, originName = originName,
            name = name, author = author, coverUrl = coverUrl, intro = intro, latestChapterTitle = latestChapterTitle,
            type = manifest.type, totalChapterCount = manifest.chapters.count { !it.isVolume },
            cachedChapterCount = manifest.chapters.count { it.cached }, zipFileName = fileName,
            updatedAt = manifest.updatedAt, manifestFileName = "$fileName.manifest.json",
        )
    }

    private companion object {
        const val INDEX = "books/cache_index.json"
        const val MAX_INDEX_BYTES = 16L * 1024 * 1024
        val ZIP = "application/zip".toMediaType()
        val JSON = "application/json".toMediaType()
        val generatedPackageName = Regex("md3-cache-[a-f0-9-]{36}\\.zip")

        fun isObjectName(name: String): Boolean =
            name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.isISOControl() }

        fun objectPath(name: String): String {
            require(isObjectName(name)) { "Invalid cloud cache object name" }
            return "books/$name"
        }
    }
}
