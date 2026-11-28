package io.legado.app.lib.cloud

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.repository.WebDavReadingProgressFile
import io.legado.app.domain.model.settings.S3Container
import io.legado.app.lib.webdav.Authorization
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ProtocolException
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
                    <Contents><Key>legado%2Fnovels%2FA%2BB+v2.txt</Key><Size>8</Size><LastModified>Tue, 24 Nov 2026 08:00:00 GMT</LastModified></Contents>
                    <CommonPrefixes><Prefix>legado%2Fnovels%2F%E4%B9%A6+%E5%BA%93%2F</Prefix></CommonPrefixes>
                    <IsTruncated>false</IsTruncated>
                </ListBucketResult>
            """.trimIndent())
        }) { endpoint ->
            val client = S3CloudStorageBackend(S3Container(
                endpoint = endpoint, bucket = "bucket", accessKey = "key", secretKey = "secret",
            ))
            val listed = client.listObjects(prefix = "novels/", directChildren = true)
            assertEquals(listOf("novels/A+B v2.txt", "novels/书 库/"), listed.map { it.key })
            assertEquals(listOf(false, true), listed.map { it.isDirectory })
            assertTrue(listed[0].lastModified > 0L)
        }
    }

    @Test
    fun webDavCreatesNestedDirectoriesAndUsesUtf8Credentials() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        var authHeader: String? = null
        withServer({ exchange ->
            val method = exchange.requestMethod
            val path = exchange.requestURI.path
            authHeader = exchange.requestHeaders.getFirst("Authorization")
            calls += "$method $path"
            exchange.requestBody.use { it.readBytes() }
            when {
                method == "PUT" && calls.count { it == "PUT $path" } == 1 -> exchange.reply(404)
                method == "PUT" -> exchange.reply(201)
                method == "MKCOL" && path == "/dav/legado/" -> exchange.reply(403)
                method == "MKCOL" -> exchange.reply(201)
                else -> exchange.reply(404)
            }
        }) { endpoint ->
            val client = WebDavCloudStorageBackend("$endpoint/dav/legado/".toHttpUrl(), "用户", "密码")
            client.put("a/b/file.json", "{}".toRequestBody())
            assertEquals(
                listOf(
                    "PUT /dav/legado/a/b/file.json",
                    "MKCOL /dav/legado/",
                    "MKCOL /dav/legado/a/",
                    "MKCOL /dav/legado/a/b/",
                    "PUT /dav/legado/a/b/file.json",
                ),
                calls,
            )
            assertEquals(
                okhttp3.Credentials.basic("用户", "密码", java.nio.charset.StandardCharsets.UTF_8),
                authHeader,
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

    @Test
    fun legacyWebDavUsesPlatformTlsAndReportsServerFailures() = runBlocking {
        val defaults = OkHttpClient()
        assertEquals(defaults.hostnameVerifier, cloudHttpClient.hostnameVerifier)
        assertEquals(
            defaults.x509TrustManager!!.acceptedIssuers.toSet(),
            cloudHttpClient.x509TrustManager!!.acceptedIssuers.toSet(),
        )
        assertFalse(cloudHttpClient.followSslRedirects)

        val authorization = Authorization("account", "test-password")
        withServer({ exchange ->
            val status = when (exchange.requestURI.path) {
                "/moved" -> {
                    exchange.responseHeaders.add("Location", "/ready")
                    301
                }
                "/ready" -> if (exchange.requestMethod == "PROPFIND" &&
                    exchange.requestHeaders.getFirst("Authorization") == authorization.data) 207 else 401
                "/unavailable" -> 503
                else -> 403
            }
            exchange.reply(status)
        }) { endpoint ->
            assertTrue(WebDav("$endpoint/ready", authorization).check())
            assertTrue(WebDav("$endpoint/moved", authorization).check())
            assertFalse(WebDav("$endpoint/denied", authorization).check())
            val failure = runCatching { WebDav("$endpoint/unavailable", authorization).check() }.exceptionOrNull()
            assertTrue(failure is WebDavException)
        }
    }

    @Test
    fun legacyWebDavFollowsProviderDownloadRedirectWithoutCredentials() = runBlocking {
        val auth = Authorization("account", "test-password")
        withServer({ exchange ->
            val status = if (exchange.requestHeaders.getFirst("Authorization") == null) 200 else 403
            exchange.reply(status, "book")
        }) { content ->
            withServer({ exchange ->
                exchange.responseHeaders.add("Location", "$content/book")
                exchange.reply(302)
            }) { endpoint ->
                assertEquals("book", WebDav("$endpoint/book", auth).download().decodeToString())
            }
        }
    }

    @Test
    fun progressReadsFollowProviderRedirectsButConditionalWritesStayAtTheDavOrigin() = runBlocking {
        val delivered = CopyOnWriteArrayList<String>()
        val progress = """{"name":"Two Books","author":"Author","durChapterIndex":4,"durChapterPos":3,"durChapterTime":25}"""
        withServer({ exchange ->
            delivered += "${exchange.requestMethod}:${exchange.requestHeaders.getFirst("Authorization")}"
            exchange.reply(200, progress)
        }) { content ->
            withServer({ exchange ->
                exchange.responseHeaders.add("Location", "$content/head")
                exchange.reply(307)
            }) { dav ->
                val backend = WebDavCloudStorageBackend(
                    "$dav/dav/".toHttpUrl(), "account", "test-password", encodedPaths = true,
                )
                val file = WebDavReadingProgressFile(backend, "Two Books", "Author")
                assertEquals(4, file.head()?.progress?.durChapterIndex)
                val result = runCatching {
                    backend.put("bookProgress/head.json", "{}".toRequestBody(), CloudWriteCondition.Matches("\"old\""))
                }
                assertTrue(result.exceptionOrNull() is ProtocolException)
                assertEquals(listOf("GET:null"), delivered.toList())
            }
        }
    }

    @Test
    fun sameOriginDavRedirectRetainsWriteBodyVersionAndAuthentication() = runBlocking {
        val calls = CopyOnWriteArrayList<List<String>>()
        withServer({ exchange ->
            if (exchange.requestURI.path == "/dav/head.json") {
                exchange.responseHeaders.add("Location", "/objects/head.json")
                exchange.reply(302)
            } else {
                calls += listOf(
                    exchange.requestMethod, exchange.requestHeaders.getFirst("If-Match").orEmpty(),
                    exchange.requestHeaders.getFirst("Authorization").orEmpty(), exchange.requestBody.reader().readText(),
                )
                exchange.reply(204)
            }
        }) { dav ->
            val backend = WebDavCloudStorageBackend("$dav/dav/".toHttpUrl(), "account", "test-password")
            backend.put("head.json", "updated".toRequestBody(), CloudWriteCondition.Matches("\"old\""))
            assertEquals(listOf(listOf("PUT", "\"old\"", Authorization("account", "test-password").data, "updated")), calls.toList())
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
