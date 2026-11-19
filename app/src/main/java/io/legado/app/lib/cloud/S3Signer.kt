package io.legado.app.lib.cloud

import okhttp3.Request
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** AWS SigV4 for S3, adapted from Legado Archive (GPL-3.0). */
internal object S3Signer {
    private val dateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC)
    val emptyPayloadHash: String = sha256(ByteArray(0))

    fun sign(request: Request, config: S3Config, payloadHash: String, now: Instant = Instant.now()): Request {
        val url = request.url
        val timestamp = dateTime.format(now)
        val date = timestamp.substring(0, 8)
        val host = if (':' in url.host) "[${url.host}]" else url.host
        val port = if (url.port == if (url.isHttps) 443 else 80) "" else ":${url.port}"
        val headers = sortedMapOf(
            "host" to "$host$port",
            "x-amz-content-sha256" to payloadHash,
            "x-amz-date" to timestamp,
        )
        config.sessionToken?.let { headers["x-amz-security-token"] = it }
        for (name in listOf("range", "if-match", "if-none-match")) {
            request.header(name)?.let { headers[name] = it }
        }

        val query = (0 until url.querySize).map { index ->
            encodeS3(url.queryParameterName(index)) to encodeS3(url.queryParameterValue(index).orEmpty())
        }.sortedWith(compareBy({ it.first }, { it.second }))
            .joinToString("&") { (name, value) -> "$name=$value" }
        val signedHeaders = headers.keys.joinToString(";")
        val canonical = listOf(
            request.method,
            url.encodedPath,
            query,
            headers.entries.joinToString("") { "${it.key}:${it.value.trim()}\n" },
            signedHeaders,
            payloadHash,
        ).joinToString("\n")
        val scope = "$date/${config.region}/s3/aws4_request"
        val stringToSign = listOf("AWS4-HMAC-SHA256", timestamp, scope, sha256(canonical.toByteArray()))
            .joinToString("\n")
        val dateKey = hmac("AWS4${config.secretKey}".toByteArray(), date)
        val regionKey = hmac(dateKey, config.region)
        val signingKey = hmac(hmac(regionKey, "s3"), "aws4_request")
        val signature = hmac(signingKey, stringToSign).toHex()
        return request.newBuilder().apply {
            headers.forEach { (name, value) -> header(name, value) }
            header(
                "Authorization",
                "AWS4-HMAC-SHA256 Credential=${config.accessKey}/$scope,SignedHeaders=$signedHeaders,Signature=$signature",
            )
        }.build()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun hmac(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(text.toByteArray())
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }
}
