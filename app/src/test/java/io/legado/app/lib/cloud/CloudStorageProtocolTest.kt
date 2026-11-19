package io.legado.app.lib.cloud

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.domain.model.settings.S3Container
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

class CloudStorageProtocolTest {
    @Test
    fun matchesAwsPublishedGetObjectSignature() {
        val config = S3Config(
            S3Container(
                endpoint = "https://examplebucket.s3.amazonaws.com",
                pathStyle = false,
                accessKey = "AKIAIOSFODNN7EXAMPLE",
                secretKey = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            ),
        )
        val request = Request.Builder().url(config.url("test.txt")).header("Range", "bytes=0-9").build()
        val signed = S3Signer.sign(request, config, S3Signer.emptyPayloadHash, Instant.parse("2013-05-24T00:00:00Z"))
        assertEquals("examplebucket.s3.amazonaws.com", signed.header("Host"))
        assertEquals(
            "f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41",
            signed.header("Authorization")?.substringAfter("Signature="),
        )
    }

    @Test
    fun recognizesR2AddressesAndEncodesObjectNames() {
        val config = S3Config(
            S3Container(
                endpoint = "https://catalog.cloudflarestorage.com/account/bucket",
                accessKey = "key", secretKey = "secret", sessionToken = "test/token",
            ),
        )
        assertEquals("auto", config.region)
        val url = config.url("legado/books/第 1+*.zip")
        assertEquals("https://account.r2.cloudflarestorage.com/bucket/legado/books/%E7%AC%AC%201%2B%2A.zip", url.toString())
        val request = S3Signer.sign(Request.Builder().url(url).build(), config, S3Signer.emptyPayloadHash)
        assertEquals("test/token", request.header("x-amz-security-token"))
        assertTrue(request.header("Authorization").orEmpty().contains(";x-amz-security-token,"))
    }

    @Test
    fun listsObjectsAcrossContinuationPages() = runBlocking {
        val queries = CopyOnWriteArrayList<String>()
        withServer({ exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty()
            queries += query
            if ("continuation-token=" in query) {
                exchange.reply(200, """<ListBucketResult><EncodingType>url</EncodingType>
                    <Contents><Key>legado%2Fbackup%C3%A9.zip</Key><Size>2</Size><LastModified>2026-01-01T00:00:00Z</LastModified></Contents>
                    <IsTruncated>false</IsTruncated></ListBucketResult>""".trimIndent())
            } else {
                exchange.reply(200, """<ListBucketResult><EncodingType>url</EncodingType>
                    <Contents><Key>legado%2Fbackup%2B1.zip</Key><Size>1</Size></Contents>
                    <IsTruncated>true</IsTruncated><NextContinuationToken>a+/=</NextContinuationToken></ListBucketResult>""".trimIndent())
            }
        }) { endpoint ->
            val client = S3CloudStorageBackend(S3Container(
                endpoint = endpoint, bucket = "bucket", accessKey = "key", secretKey = "secret",
            ))
            val objects = client.listObjects(prefix = "backup", directChildren = true)
            assertEquals(listOf("backup+1.zip", "backupé.zip"), objects.map { it.key })
            assertEquals(listOf(1L, 2L), objects.map { it.size })
            assertEquals(2, queries.size)
            assertTrue(queries[1].contains("continuation-token=a%2B%2F%3D"))
        }
    }

    @Test
    fun listsEncodedCommonPrefixesAlongsideBooks() = runBlocking {
        withServer({ exchange ->
            assertTrue(exchange.requestURI.query.contains("prefix=legado/novels/"))
            assertTrue(exchange.requestURI.query.contains("delimiter=/"))
            exchange.reply(200, """
                <ListBucketResult><EncodingType>url</EncodingType>
                    <Contents><Key>legado%2Fnovels%2FA%2BB.txt</Key><Size>8</Size></Contents>
                    <CommonPrefixes><Prefix>legado%2Fnovels%2F%E4%B9%A6%20%E5%BA%93%2F</Prefix></CommonPrefixes>
                    <IsTruncated>false</IsTruncated>
                </ListBucketResult>
            """.trimIndent())
        }) { endpoint ->
            val client = S3CloudStorageBackend(S3Container(
                endpoint = endpoint, bucket = "bucket", accessKey = "key", secretKey = "secret",
            ))
            assertEquals(
                listOf(
                    S3Object("novels/A+B.txt", 8, 0),
                    S3Object("novels/书 库/", 0, 0, isDirectory = true),
                ),
                client.listObjects(prefix = "novels/", directChildren = true),
            )
        }
    }

    @Test
    fun webDavCreatesCacheDirectoryAndPreservesWritePreconditions() = runBlocking {
        val calls = CopyOnWriteArrayList<Pair<String, String?>>()
        withServer({ exchange ->
            val method = exchange.requestMethod
            val path = exchange.requestURI.path
            calls += "$method $path" to exchange.requestHeaders.getFirst("If-None-Match")
            exchange.requestBody.use { it.readBytes() }
            when {
                method == "PUT" && calls.count { it.first == "PUT $path" } == 1 -> exchange.reply(409)
                method == "PUT" -> exchange.reply(201)
                method == "MKCOL" -> exchange.reply(201)
                else -> exchange.reply(404)
            }
        }) { endpoint ->
            val client = WebDavCloudStorageBackend("$endpoint/dav/legado/".toHttpUrl(), "test", "password")
            client.put("books/cache_index.json", "{}".toRequestBody(), CloudWriteCondition.Absent)
            assertEquals(
                listOf(
                    "PUT /dav/legado/books/cache_index.json" to "*",
                    "MKCOL /dav/legado/" to null,
                    "MKCOL /dav/legado/books/" to null,
                    "PUT /dav/legado/books/cache_index.json" to "*",
                ),
                calls,
            )
        }
    }

    private suspend fun withServer(handler: (HttpExchange) -> Unit, action: suspend (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { handler(it) }
        server.start()
        try {
            action("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.reply(code: Int, content: String = "") {
        val bytes = content.toByteArray()
        sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
