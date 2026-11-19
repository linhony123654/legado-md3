package io.legado.app.lib.cloud

import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import java.io.InputStream

internal class WebDavCloudStorageBackend(
    private val root: HttpUrl,
    account: String,
    password: String,
    private val client: OkHttpClient = cloudHttpClient,
) : CloudStorageBackend {
    private val auth = Credentials.basic(account, password)

    override suspend fun <T> read(path: String, decode: suspend (InputStream) -> T): CloudRead<T>? =
        withContext(IO) {
            client.cloudCall(request(url(path)).build()).use {
                if (it.code == 404) return@withContext null
                it.checkStatus("WebDAV")
                CloudRead(decode(it.body.byteStream()), it.header("ETag"))
            }
        }

    override suspend fun put(path: String, body: RequestBody, condition: CloudWriteCondition?) {
        val target = url(path)
        val upload = request(target).put(body).withCondition(condition).build()
        val result = client.cloudCall(upload).use {
            if (it.code == 404 || it.code == 409 && condition !is CloudWriteCondition.Matches) false
            else {
                it.checkStatus("WebDAV")
                true
            }
        }
        if (result) return
        val directory = target.newBuilder().removePathSegment(target.pathSize - 1).addPathSegment("").build()
        createDirectory(root)
        if (directory != root) createDirectory(directory)
        client.cloudCall(upload).use { it.checkStatus("WebDAV") }
    }

    override suspend fun delete(path: String) {
        client.cloudCall(request(url(path)).delete().build()).use {
            if (it.code != 404) it.checkStatus("WebDAV")
        }
    }

    private suspend fun createDirectory(url: HttpUrl) {
        client.cloudCall(request(url).method("MKCOL", null).build()).use {
            if (it.code != 405) it.checkStatus("WebDAV")
        }
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("Authorization", auth)

    private fun url(path: String): HttpUrl = root.newBuilder().apply {
        path.split('/').forEach { segment ->
            require(segment.isNotEmpty() && segment != "." && segment != "..") { "Invalid WebDAV object path" }
            addPathSegment(segment)
        }
    }.build()
}
