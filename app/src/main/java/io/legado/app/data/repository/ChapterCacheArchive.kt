package io.legado.app.data.repository

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.model.CloudCachedBook
import io.legado.app.domain.model.CloudCachedChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isWebFile
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.compress.CloudZipExtractor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val chapterCacheJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun Book.supportsChapterCloudCache(): Boolean =
    !isLocal && !isAudio && !isImage && !isVideo && !isWebFile

@Serializable
internal data class ChapterCacheIndex(val version: Int = 1, val items: List<CloudCachedBook> = emptyList())

@Serializable
internal data class ChapterCacheManifest(
    val version: Int = 1,
    val bookUrl: String = "",
    val tocUrl: String = "",
    val origin: String = "",
    val originName: String = "",
    val name: String = "",
    val author: String = "",
    val kind: String? = null,
    val coverUrl: String? = null,
    val intro: String? = null,
    val type: Int = BookType.text,
    val folderName: String = "",
    val latestChapterTitle: String? = null,
    val totalChapterNum: Int = 0,
    val updatedAt: Long = 0,
    val chapters: List<CloudManifestChapter> = emptyList(),
) {
    fun book(): Book = Book(
        bookUrl = bookUrl,
        tocUrl = tocUrl,
        origin = origin,
        originName = originName,
        name = name,
        author = author,
        kind = kind,
        coverUrl = coverUrl,
        intro = intro,
        latestChapterTitle = latestChapterTitle,
        type = BookType.text,
        totalChapterNum = chapters.size,
        canUpdate = false,
    )

    fun checkIdentity(expected: CloudCachedBook) {
        require(version == 1 && name.isNotBlank() && expected.matchesSource(bookUrl, origin) &&
            chapters.isNotEmpty() && chapters.all { it.url.isNotBlank() && it.index >= 0 } &&
            chapters.distinctBy { it.url }.size == chapters.size &&
            chapters.distinctBy { it.index }.size == chapters.size &&
            origin != BookType.localTag && !origin.startsWith(BookType.webDavTag) &&
            type and BookType.local == 0
        ) { "Cloud cache manifest does not match this book" }
    }
}

@Serializable
internal data class CloudManifestChapter(
    val index: Int = 0,
    val title: String = "",
    val isVolume: Boolean = false,
    val url: String = "",
    val baseUrl: String = "",
    val isVip: Boolean = false,
    val isPay: Boolean = false,
    val resourceUrl: String? = null,
    val tag: String? = null,
    val wordCount: String? = null,
    val start: Long? = null,
    val end: Long? = null,
    val startFragmentId: String? = null,
    val endFragmentId: String? = null,
    val variable: String? = null,
    val tocLevel: Int = 0,
    val cached: Boolean = false,
) {
    fun chapter(bookUrl: String): BookChapter = BookChapter(
        url = url, title = title, isVolume = isVolume, tocLevel = tocLevel, baseUrl = baseUrl,
        bookUrl = bookUrl, index = index, isVip = isVip, isPay = isPay, resourceUrl = resourceUrl,
        tag = tag, wordCount = wordCount, start = start, end = end, startFragmentId = startFragmentId,
        endFragmentId = endFragmentId, variable = variable,
    )

    fun summary() = CloudCachedChapter(url, title, index, cached && !isVolume)

    companion object {
        fun from(chapter: BookChapter, index: Int = chapter.index) = with(chapter) {
            CloudManifestChapter(
                index, title, isVolume, url, baseUrl, isVip, isPay, resourceUrl, tag, wordCount,
                start, end, startFragmentId, endFragmentId, variable, tocLevel,
            )
        }
    }
}

internal class ChapterCacheArchive(val directory: File, val manifest: ChapterCacheManifest) {
    fun content(chapter: CloudManifestChapter): File? {
        val entry = chapter.chapter(manifest.bookUrl)
        // Archive stores online chapter bodies by absolute URL, with a legacy title-based fallback.
        val url = runCatching { entry.getAbsoluteURL() }.getOrDefault(entry.url)
        val archiveFile = File(directory, "c-${MD5Utils.md5Encode16("url|$url")}.nb")
        return archiveFile.takeIf { it.isFile && it.length() > 0 }
            ?: findChapterFile(directory, entry, "nb")
    }

    companion object {
        const val MANIFEST_NAME = "cache_manifest.json"
        const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024

        suspend fun unpack(zip: File, dest: File, book: CloudCachedBook): ChapterCacheArchive {
            CloudZipExtractor.extract(zip, dest)
            val payload = dest.takeIf { File(it, MANIFEST_NAME).isFile }
                ?: dest.listFiles()?.singleOrNull { it.isDirectory && File(it, MANIFEST_NAME).isFile }
                ?: throw IOException("Cloud cache archive has no chapter manifest")
            val manifest = File(payload, MANIFEST_NAME).inputStream().buffered().use {
                chapterCacheJson.decodeFromString<ChapterCacheManifest>(it.readUtf8(MAX_MANIFEST_BYTES))
            }
            manifest.checkIdentity(book)
            return ChapterCacheArchive(payload, manifest)
        }

        suspend fun pack(
            book: Book,
            chapters: List<BookChapter>,
            previous: ChapterCacheArchive?,
            zip: File,
        ): ChapterCacheManifest {
            val localDir = File(BookHelp.cachePath, book.getFolderName())
            val context = currentCoroutineContext()
            val entries = mutableListOf<CloudManifestChapter>()
            val images = linkedMapOf<String, File>()
            val localUrls = chapters.mapTo(hashSetOf()) { it.url }
            val remoteChapters = previous?.manifest?.chapters?.associateBy { it.url }.orEmpty()
            val newIndices = generateSequence((chapters.maxOfOrNull { it.index } ?: -1) + 1) { it + 1 }.iterator()
            val oldOnly = remoteChapters.values.filter { it.url !in localUrls }
                .map { it.copy(index = newIndices.next()) }
            ZipOutputStream(zip.outputStream().buffered()).use { output ->
                val requested = chapters.map { CloudManifestChapter.from(it) } + oldOnly
                for (entry in requested) {
                    context.ensureActive()
                    val local = if (entry.url in localUrls) {
                        findChapterFile(localDir, entry.chapter(book.bookUrl), "nb")
                    } else null
                    val remoteChapter = remoteChapters[entry.url]?.takeIf { it.cached }
                    val from = if (entry.isVolume) null else local ?: remoteChapter?.let { previous?.content(it) }
                    if (from != null) {
                        val name = entry.chapter(book.bookUrl).getFileName()
                        output.writeFile(name, from)
                        val oldFont = remoteChapter?.let {
                            previous?.directory?.let { dir -> findChapterFile(dir, it.chapter(book.bookUrl), "ttf") }
                        }
                        val font = findChapterFile(localDir, entry.chapter(book.bookUrl), "ttf") ?: oldFont
                        font?.let { output.writeFile(entry.chapter(book.bookUrl).getFileName("ttf"), it) }
                        collectImages(File(from.parentFile, "images"), images)
                    }
                    entries += entry.copy(cached = from != null)
                }
                check(entries.any { it.cached }) { "This book has no cached chapters to upload" }
                previous?.let { collectImages(File(it.directory, "images"), images) }
                collectImages(File(localDir, "images"), images)
                for ((name, file) in images) output.writeFile("images/$name", file)
                val manifest = ChapterCacheManifest(
                    bookUrl = book.bookUrl, tocUrl = book.tocUrl, origin = book.origin,
                    originName = book.originName, name = book.name, author = book.author, kind = book.kind,
                    coverUrl = book.coverUrl, intro = book.intro, type = BookType.text, folderName = book.getFolderName(),
                    latestChapterTitle = book.latestChapterTitle, totalChapterNum = entries.size,
                    updatedAt = System.currentTimeMillis(), chapters = entries,
                )
                val bytes = chapterCacheJson.encodeToString(manifest).toByteArray()
                if (bytes.size > MAX_MANIFEST_BYTES) throw IOException("Cloud cache manifest is too large")
                output.putNextEntry(ZipEntry(MANIFEST_NAME))
                output.write(bytes)
                output.closeEntry()
                return manifest
            }
        }

        private suspend fun ZipOutputStream.writeFile(name: String, file: File) {
            putNextEntry(ZipEntry(name))
            file.inputStream().buffered().use {
                it.copyBoundedTo(this, CloudZipExtractor.MAX_ARCHIVE_BYTES)
            }
            closeEntry()
        }
    }
}

internal fun findChapterFile(directory: File, chapter: BookChapter, suffix: String): File? {
    val name = chapter.getFileName(suffix)
    val current = File(File(directory, name.substringBeforeLast('.')), name)
    return current.takeIf { it.isFile && it.length() != 0L }
        ?: File(directory, name).takeIf { it.isFile && it.length() != 0L }
}

internal fun collectImages(directory: File, into: MutableMap<String, File>) {
    directory.listFiles()?.forEach { image ->
        if (image.isFile && image.name.matches(cacheImageName)) into[image.name] = image
    }
}

internal suspend fun copyCacheFileIfMissing(source: File, destination: File): Boolean {
    if (destination.exists()) return false
    val parent = checkNotNull(destination.parentFile)
    check(parent.mkdirs() || parent.isDirectory)
    val staging = File.createTempFile(".cloud-cache-", ".tmp", parent)
    try {
        source.inputStream().buffered().use { input ->
            staging.outputStream().buffered().use { input.copyBoundedTo(it, CloudZipExtractor.MAX_ARCHIVE_BYTES) }
        }
        Files.move(staging.toPath(), destination.toPath())
        return true
    } catch (_: FileAlreadyExistsException) {
        return false
    } finally {
        staging.delete()
    }
}

internal suspend fun InputStream.readUtf8(maximumBytes: Long): String {
    val output = ByteArrayOutputStream()
    copyBoundedTo(output, maximumBytes)
    return output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
}

private val cacheImageName = Regex("[a-fA-F0-9]{16}\\.[a-zA-Z0-9]{1,10}")
