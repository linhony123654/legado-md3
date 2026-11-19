package io.legado.app.lib.cloud

import io.legado.app.help.http.await
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

internal interface CloudStorageBackend {
    suspend fun <T> read(path: String, decode: suspend (InputStream) -> T): CloudRead<T>?
    suspend fun put(path: String, body: RequestBody, condition: CloudWriteCondition? = null)
    suspend fun delete(path: String)
}

internal data class CloudRead<T>(val contents: T, val etag: String?)

internal sealed interface CloudWriteCondition {
    data object Absent : CloudWriteCondition
    data class Matches(val etag: String) : CloudWriteCondition
}

internal fun Request.Builder.withCondition(condition: CloudWriteCondition?) = apply {
    when (condition) {
        null -> Unit
        CloudWriteCondition.Absent -> header("If-None-Match", "*")
        is CloudWriteCondition.Matches -> header("If-Match", condition.etag)
    }
}

internal class CloudHttpException(val status: Int, method: String, provider: String) :
    IOException("$provider $method: HTTP $status")

internal fun Response.checkStatus(provider: String) {
    if (!isSuccessful) throw CloudHttpException(code, request.method, provider)
}

internal val cloudHttpClient: OkHttpClient by lazy {
    // Cloud credentials use platform TLS validation and are never forwarded by a redirect.
    OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
}

internal suspend fun OkHttpClient.cloudCall(request: Request): Response = newCall(request).await()

internal suspend fun InputStream.copyBoundedTo(output: OutputStream, maximumBytes: Long): Long {
    val context = currentCoroutineContext()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var size = 0L
    while (true) {
        context.ensureActive()
        val count = read(buffer)
        if (count < 0) return size
        size += count
        if (size > maximumBytes) throw IOException("Cloud file exceeds the allowed size")
        output.write(buffer, 0, count)
    }
}
