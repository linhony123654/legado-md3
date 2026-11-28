package io.legado.app.lib.cloud

import io.legado.app.lib.webdav.executeWebDavRequest
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody
import java.io.InputStream
import java.nio.charset.StandardCharsets

internal class WebDavCloudStorageBackend(
    private val root: HttpUrl,
    account: String,
    password: String,
    private val encodedPaths: Boolean = false,
) : CloudStorageBackend {
    private val auth = Credentials.basic(account, password, StandardCharsets.UTF_8)

    override suspend fun <T> read(path: String, decode: suspend (InputStream) -> T): CloudRead<T>? =
        withContext(IO) {
            executeWebDavRequest(request(url(path)).build()).use {
                if (it.code == 404) return@withContext null
                it.checkStatus("WebDAV")
                CloudRead(decode(it.body.byteStream()), it.header("ETag"))
            }
        }

    override suspend fun put(path: String, body: RequestBody, condition: CloudWriteCondition?) {
        val target = url(path)
        val upload = request(target).put(body).withCondition(condition).build()
        val result = executeWebDavRequest(upload).use {
            if (it.code == 404 || it.code == 409 && condition !is CloudWriteCondition.Matches) false
            else {
                it.checkStatus("WebDAV")
                true
            }
        }
        if (result) return
        createDirectory(root)
        val segments = path.split('/').dropLast(1)
        if (segments.isNotEmpty()) {
            val builder = root.newBuilder()
            segments.forEach { segment ->
                if (encodedPaths) builder.addEncodedPathSegment(segment) else builder.addPathSegment(segment)
                createDirectory(builder.build().newBuilder().addPathSegment("").build())
            }
        }
        executeWebDavRequest(upload).use { it.checkStatus("WebDAV") }
    }

    override suspend fun delete(path: String) {
        executeWebDavRequest(request(url(path)).delete().build()).use {
            if (it.code != 404) it.checkStatus("WebDAV")
        }
    }

    private suspend fun createDirectory(url: HttpUrl) {
        executeWebDavRequest(request(url).method("MKCOL", null).build()).use {
            if (it.code !in existingDirectoryStatuses) it.checkStatus("WebDAV")
        }
    }

    private companion object {
        val existingDirectoryStatuses = setOf(301, 403, 405, 409)
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("Authorization", auth)

    private fun url(path: String): HttpUrl = root.newBuilder().apply {
        path.split('/').forEach { segment ->
            require(segment.isNotEmpty() && segment != "." && segment != "..") { "Invalid WebDAV object path" }
            if (encodedPaths) addEncodedPathSegment(segment) else addPathSegment(segment)
        }
    }.build()
}
