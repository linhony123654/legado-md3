package io.legado.app.lib.cloud

import io.legado.app.domain.model.settings.S3Container
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal data class S3Object(
    val key: String,
    val size: Long,
    val lastModified: Long,
    val isDirectory: Boolean = false,
)

internal class S3CloudStorageBackend(
    container: S3Container,
    private val client: OkHttpClient = cloudHttpClient,
) : CloudStorageBackend {
    private val config = S3Config(container)

    suspend fun test() {
        listPage(config.prefix, null, null, maxKeys = 1)
    }

    suspend fun listObjects(
        prefix: String = "",
        directChildren: Boolean = false,
        maxPages: Int = MAX_LIST_PAGES,
    ): List<S3Object> {
        val result = mutableListOf<S3Object>()
        val tokens = hashSetOf<String>()
        var token: String? = null
        var pages = 0
        do {
            if (++pages > maxPages) throw IOException("S3 listing exceeded maximum page limit ($maxPages)")
            val page = listPage(config.prefix + prefix, token, if (directChildren) "/" else null)
            result += page.objects
            token = page.next
            if (token != null && !tokens.add(token)) throw IOException("Repeated S3 listing continuation token")
        } while (token != null)
        return result
    }

    suspend fun objectSize(path: String): Long? = withContext(IO) {
        val request = signed(Request.Builder().url(config.url(config.prefix + path)).head().build())
        client.cloudCall(request).use {
            if (it.code == 404) return@withContext null
            it.checkStatus("S3")
            it.header("Content-Length")?.toLongOrNull()
                ?: throw IOException("S3 object size is unavailable")
        }
    }

    override suspend fun <T> read(path: String, decode: suspend (InputStream) -> T): CloudRead<T>? =
        withContext(IO) {
            val request = signed(Request.Builder().url(config.url(config.prefix + path)).build())
            client.cloudCall(request).use {
                if (it.code == 404) return@withContext null
                it.checkStatus("S3")
                CloudRead(decode(it.body.byteStream()), it.header("ETag"))
            }
        }

    override suspend fun put(path: String, body: RequestBody, condition: CloudWriteCondition?) {
        withContext(IO) {
            val context = currentCoroutineContext()
            val uploadBody = if (body.isOneShot()) {
                val buffered = Buffer()
                body.writeTo(buffered)
                buffered.readByteArray().toRequestBody(body.contentType())
            } else {
                body
            }
            val hashing = HashingSink.sha256(blackholeSink())
            hashing.buffer().use(uploadBody::writeTo)
            context.ensureActive()
            val request = Request.Builder()
                .url(config.url(config.prefix + path)).put(uploadBody).withCondition(condition).build()
            client.cloudCall(signed(request, hashing.hash.hex())).use { it.checkStatus("S3") }
        }
    }

    override suspend fun delete(path: String) = withContext(IO) {
        val request = signed(Request.Builder().url(config.url(config.prefix + path)).delete().build())
        client.cloudCall(request).use { it.checkStatus("S3") }
    }

    private suspend fun listPage(prefix: String, token: String?, delimiter: String?, maxKeys: Int? = null): Page =
        withContext(IO) {
            val url: HttpUrl = config.url().newBuilder().apply {
                addQueryParameter("list-type", "2")
                addQueryParameter("encoding-type", "url")
                addQueryParameter("prefix", prefix)
                token?.let { addQueryParameter("continuation-token", it) }
                delimiter?.let { addQueryParameter("delimiter", it) }
                maxKeys?.let { addQueryParameter("max-keys", it.toString()) }
            }.build()
            val request = signed(Request.Builder().url(url).build())
            client.cloudCall(request).use { response ->
                response.checkStatus("S3")
                val root = Jsoup.parse(response.body.string(), "", Parser.xmlParser())
                    .children().firstOrNull { it.tagName().substringAfter(':') == "ListBucketResult" }
                    ?: throw IOException("Invalid S3 listing response")
                val encoded = root.field("EncodingType") == "url"
                fun relativeKey(rawKey: String): String {
                    val key = if (encoded) URLDecoder.decode(rawKey, "UTF-8") else rawKey
                    if (!key.startsWith(prefix)) throw IOException("S3 listing returned an unrelated object")
                    return key.removePrefix(config.prefix)
                }
                val objects = root.children().filter { it.tagName().substringAfter(':') == "Contents" }.map {
                    val rawKey = it.field("Key") ?: throw IOException("S3 object has no key")
                    val size = it.field("Size")?.toLongOrNull()?.takeIf { length -> length >= 0 }
                        ?: throw IOException("S3 object has invalid size")
                    val modified = it.field("LastModified")?.let(::parseLastModified) ?: 0L
                    S3Object(relativeKey(rawKey), size, modified)
                }
                val folders = root.children().filter { delimiter != null && it.tagName().substringAfter(':') == "CommonPrefixes" }
                    .mapNotNull { item ->
                        item.field("Prefix")?.let(::relativeKey)?.takeIf { it.endsWith('/') }
                            ?.let { S3Object(it, 0, 0, isDirectory = true) }
                    }
                val next = if (root.field("IsTruncated") == "true") {
                    root.field("NextContinuationToken")?.takeIf(String::isNotEmpty)
                        ?: throw IOException("S3 listing is missing its continuation token")
                } else null
                Page(objects + folders, next)
            }
        }

    private fun signed(request: Request, payloadHash: String = S3Signer.emptyPayloadHash): Request =
        S3Signer.sign(request, config, payloadHash)

    private fun parseLastModified(value: String): Long =
        runCatching { Instant.parse(value).toEpochMilli() }.getOrElse {
            runCatching {
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrDefault(0L)
        }

    private fun Element.field(name: String): String? =
        children().firstOrNull { it.tagName().substringAfter(':') == name }?.wholeText()

    private data class Page(val objects: List<S3Object>, val next: String?)

    private companion object {
        const val MAX_LIST_PAGES = 1000
    }
}
