package io.legado.app.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.legado.app.constant.AppPattern
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.ReadingAssetKind
import io.legado.app.domain.model.settings.CloudManagerConnection
import io.legado.app.help.storage.ReadingAssetDirectory
import io.legado.app.help.storage.acceptsAssetName
import io.legado.app.help.storage.installReadingAsset
import io.legado.app.lib.cloud.cloudCall
import io.legado.app.lib.cloud.cloudHttpClient
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.externalFiles
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

@Serializable
internal data class CloudFileLibrary(val id: String, val name: String, val kind: String)

@Serializable
internal data class ManagedCloudFile(
    val path: String,
    val size: Long,
    val modified: Long,
    val etag: String? = null,
    val directory: Boolean,
    val trashId: String? = null,
)

@Serializable
internal data class ManagedCloudFilePage(
    val entries: List<ManagedCloudFile>,
    val cursor: String? = null,
)

internal enum class CloudFileAction(val endpoint: String) {
    Move("move"), Trash("trash"), Restore("restore"), Purge("purge"),
}

internal class CloudManagerException(val reason: String) : IOException(reason)

internal class CloudManagerRepository(
    private val context: Context,
    private val settings: BackupSettingsGateway,
) {
    val address: String?
        get() = settings.currentSettings.cloudManager?.url

    suspend fun connect(address: String, token: String): List<CloudFileLibrary> {
        val normalized = normalizeServiceBaseUrl(address)
            ?: throw CloudManagerException("invalid_address")
        val cleanToken = token.trim().ifBlank {
            settings.currentSettings.cloudManager?.token.orEmpty()
        }
        if (!tokenFormat.matches(cleanToken)) throw CloudManagerException("unauthorized")
        val connection = CloudManagerConnection(normalized, cleanToken)
        val libraries = libraries(connection)
        settings.update { it.copy(cloudManager = connection) }
        return libraries
    }

    suspend fun disconnect() = settings.update { it.copy(cloudManager = null) }

    suspend fun libraries(): List<CloudFileLibrary> = libraries(connection())

    suspend fun list(library: String, folder: String, trash: Boolean, cursor: String?): ManagedCloudFilePage =
        withContext(IO) {
            val connection = connection()
            val url = fileURL(connection, library, if (trash) "trash" else "objects").apply {
                if (folder.isNotEmpty() && !trash) addQueryParameter("prefix", folder)
                cursor?.let { addQueryParameter("cursor", it) }
            }.build()
            cloudHttpClient.cloudCall(request(connection, url).build()).use { response ->
                response.requireSuccess()
                json.decodeFromString(response.readBoundedUtf8(MaxJsonBytes))
            }
        }

    suspend fun mutate(
        library: String,
        action: CloudFileAction,
        path: String,
        etag: String,
        trashId: String?,
        destination: String?,
    ) = withContext(IO) {
        val connection = connection()
        val url = fileURL(connection, library, action.endpoint).build()
        val body = json.encodeToString(FileMutation(path, etag, trashId, destination))
        val mutation = request(connection, url).post(body.toRequestBody(jsonType)).build()
        cloudHttpClient.cloudCall(mutation).use { it.requireSuccess() }
    }

    suspend fun upload(
        library: String,
        folder: String,
        uri: Uri,
        replacementPath: String?,
        etag: String?,
    ) = withContext(IO) {
        val connection = connection()
        val resolver = context.contentResolver
        val path = if (replacementPath != null) {
            replacementPath
        } else {
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
            if (name.isBlank() || '/' in name || '\\' in name) throw CloudManagerException("invalid_path")
            listOf(folder, name).filter(String::isNotEmpty).joinToString("/")
        }
        val staged = File.createTempFile(".cloud-upload-", ".tmp", context.cacheDir)
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("Unable to open upload")
            input.use {
                staged.outputStream().buffered().use { output -> it.copyBoundedTo(output, MaxUploadBytes) }
            }
            val url = fileURL(connection, library, "file").addQueryParameter("path", path).build()
            val upload = request(connection, url).apply {
                if (replacementPath == null) header("If-None-Match", "*")
                else header("If-Match", requireNotNull(etag))
            }.put(staged.asRequestBody(binaryType)).build()
            cloudHttpClient.cloudCall(upload).use { it.requireSuccess() }
        } finally {
            staged.delete()
        }
    }

    suspend fun importFile(library: CloudFileLibrary, path: String) = withContext(IO) {
        val name = path.substringAfterLast('/')
        val connection = connection()
        if (!canImport(library.kind, name)) throw CloudManagerException("invalid_path")
        val url = fileURL(connection, library.id, "file").addQueryParameter("path", path).build()
        cloudHttpClient.cloudCall(request(connection, url).build()).use { response ->
            response.requireSuccess()
            response.body.byteStream().use { input ->
                when (library.kind) {
                    "images" -> installReadingAsset(
                        input, ReadingAssetDirectory.Backgrounds.localFolder(context), ReadingAssetKind.Image, name,
                    )
                    "fonts" -> installReadingAsset(
                        input, ReadingAssetDirectory.ReaderFonts.localFolder(context), ReadingAssetKind.Font, name,
                    )
                    "books" -> {
                        // Include the service and the full key so files with the same name remain distinct.
                        val identity = listOf(connection.url, library.id, path).joinToString("\u0000")
                        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString()
                        val folder = File(context.externalFiles, "remote_books/manager/$digest")
                        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) {
                            throw IOException("Unable to create book directory")
                        }
                        val staged = File.createTempFile(".download-", ".tmp", folder)
                        try {
                            staged.outputStream().buffered().use { input.copyBoundedTo(it, Long.MAX_VALUE) }
                            if (staged.length() == 0L) throw IOException("Cloud book is empty")
                            val file = File(folder, name)
                            Files.move(staged.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            LocalBook.importFile(Uri.fromFile(file))
                        } finally {
                            staged.delete()
                        }
                    }
                    else -> throw CloudManagerException("invalid_path")
                }
            }
        }
        Unit
    }

    fun canImport(kind: String, name: String): Boolean {
        if (name.isBlank() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() }) {
            return false
        }
        return when (kind) {
            "images" -> ReadingAssetKind.Image.acceptsAssetName(name)
            "fonts" -> ReadingAssetKind.Font.acceptsAssetName(name)
            "books" -> name.matches(AppPattern.bookFileRegex)
            else -> false
        }
    }

    private suspend fun libraries(connection: CloudManagerConnection): List<CloudFileLibrary> = withContext(IO) {
        val url = connection.url.toHttpUrl().newBuilder().addPathSegments("api/v1/libraries").build()
        cloudHttpClient.cloudCall(request(connection, url).build()).use {
            it.requireSuccess()
            json.decodeFromString(it.readBoundedUtf8(MaxJsonBytes))
        }
    }

    private suspend fun Response.readBoundedUtf8(maxBytes: Long): String {
        val output = ByteArrayOutputStream()
        body.byteStream().use { it.copyBoundedTo(output, maxBytes) }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun connection(): CloudManagerConnection = settings.currentSettings.cloudManager
        ?.takeIf { normalizeServiceBaseUrl(it.url) != null && tokenFormat.matches(it.token) }
        ?: throw CloudManagerException("invalid_address")

    private fun fileURL(connection: CloudManagerConnection, library: String, endpoint: String) =
        connection.url.toHttpUrl().newBuilder().addPathSegments("api/v1/libraries")
            .addPathSegment(library).addPathSegment(endpoint)

    private fun request(connection: CloudManagerConnection, url: HttpUrl) =
        Request.Builder().url(url).header("Authorization", "Bearer ${connection.token}")

    private fun Response.requireSuccess() {
        if (isSuccessful) return
        val problem = runCatching { json.decodeFromString<Problem>(peekBody(4096).string()) }.getOrNull()
        throw CloudManagerException(problem?.error ?: if (code == 401) "unauthorized" else "storage_error")
    }

    @Serializable
    private data class FileMutation(
        val path: String,
        val etag: String,
        val trashId: String? = null,
        val destination: String? = null,
    )

    @Serializable
    private data class Problem(val error: String)

    companion object {
        private const val MaxUploadBytes = 256L * 1024 * 1024
        private const val MaxJsonBytes = 16L * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }
        private val jsonType = "application/json".toMediaType()
        private val binaryType = "application/octet-stream".toMediaType()
        private val tokenFormat = Regex("[A-Za-z0-9_-]{32,128}")
    }
}
