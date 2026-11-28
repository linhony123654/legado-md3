package io.legado.app.model.remote

import android.net.Uri
import io.legado.app.constant.AppPattern.bookFileRegex
import io.legado.app.data.entities.Book
import io.legado.app.domain.model.settings.S3Container
import io.legado.app.lib.cloud.S3CloudStorageBackend
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.utils.externalFiles
import io.legado.app.utils.isContentScheme
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal class RemoteBookS3(
    private val container: S3Container,
    override val serverID: Long,
) : RemoteBookManager() {
    private val backend = S3CloudStorageBackend(container)
    override val rootBookUrl = ""

    override suspend fun getRemoteBookList(path: String): MutableList<RemoteBook> {
        require(path.isEmpty() || path.endsWith('/') && validKey(path.removeSuffix("/")))
        return backend.listObjects(path, directChildren = true).mapNotNullTo(mutableListOf()) { item ->
            val key = item.key.removeSuffix("/")
            val entry = item.key.removePrefix(path).removeSuffix("/")
            if (entry.isEmpty() || '/' in entry || !validKey(key)) return@mapNotNullTo null
            if (item.isDirectory || item.key.endsWith('/')) {
                return@mapNotNullTo RemoteBook(entry, item.key, 0, item.lastModified)
            }
            if (!entry.matches(bookFileRegex)) return@mapNotNullTo null
            RemoteBook(
                entry, item.key, item.size, item.lastModified,
                contentType = entry.substringAfterLast('.'),
                localBookUrl = localFile(item.key, entry).absolutePath,
            )
        }.distinctBy { it.path }.toMutableList()
    }

    override suspend fun downloadRemoteBook(remoteBook: RemoteBook): Uri = withContext(IO) {
        val filename = remoteBook.path.substringAfterLast('/')
        require(!remoteBook.isDir && validKey(remoteBook.path) && filename.matches(bookFileRegex))
        val file = localFile(remoteBook.path, filename)
        check(file.parentFile?.let { it.mkdirs() || it.isDirectory } == true)
        val staged = File.createTempFile(".download-", ".tmp", file.parentFile)
        try {
            val result = backend.read(remoteBook.path) { input ->
                staged.outputStream().buffered().use { input.copyBoundedTo(it, Long.MAX_VALUE) }
            }
            if (result == null || staged.length() == 0L) throw IOException("The remote book is empty or missing")
            Files.move(staged.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Uri.fromFile(file)
        } finally {
            staged.delete()
        }
    }

    override suspend fun upload(book: Book) = withContext(IO) {
        val filename = book.originName.substringAfterLast('/').ifBlank {
            Uri.parse(book.bookUrl).lastPathSegment?.substringAfterLast('/') ?: "${book.name}.txt"
        }
        require(validKey(filename)) { "Invalid S3 book filename: $filename" }
        val localUri = Uri.parse(book.bookUrl)
        val mediaType = "application/octet-stream".toMediaType()
        if (localUri.isContentScheme()) {
            val staged = File.createTempFile(".s3-upload-", ".tmp", appCtx.cacheDir)
            try {
                val input = appCtx.contentResolver.openInputStream(localUri)
                    ?: throw IOException("Unable to open local book for S3 upload")
                input.use { stream ->
                    staged.outputStream().buffered().use { stream.copyTo(it) }
                }
                backend.put(filename, staged.asRequestBody(mediaType))
            } finally {
                staged.delete()
            }
        } else {
            val file = File(localUri.path ?: book.bookUrl)
            if (!file.isFile) throw IOException("Local book file does not exist")
            backend.put(filename, file.asRequestBody(mediaType))
        }
    }

    override suspend fun delete(remoteBookUrl: String) = withContext(IO) {
        require(validKey(remoteBookUrl)) { "Invalid S3 book key" }
        backend.delete(remoteBookUrl)
    }

    private fun localFile(key: String, filename: String): File {
        // Distinguish equally named objects at different locations, even after editing a source.
        val identity = listOf(container.endpoint, container.bucket, container.prefix, key).joinToString("\u0000")
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString()
        return File(appCtx.externalFiles, "remote_books/s3/$digest/$filename")
    }

    private fun validKey(key: String): Boolean =
        key.isNotEmpty() && key.split('/').none { segment ->
            segment.isEmpty() || segment == "." || segment == ".." ||
                segment.any { it == '\\' || it.isISOControl() }
        }
}
