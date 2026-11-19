package io.legado.app.lib.cloud

import io.legado.app.domain.model.settings.S3Container
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Adapts the endpoint forms accepted by the GPL-3.0 Legado Archive S3 settings. */
internal class S3Config(container: S3Container) {
    private val address = parseAddress(container.endpoint, container.bucket, container.region, container.pathStyle)
    val region = address.region
    val accessKey = container.accessKey
    val secretKey = container.secretKey
    val sessionToken = container.sessionToken?.takeIf { it.isNotBlank() }
    val prefix = container.prefix.trim().trim('/').let { if (it.isEmpty()) "" else "$it/" }
    private val bucketUrl = address.endpoint.newBuilder().apply {
        if (address.pathStyle) {
            addPathSegment(address.bucket)
        } else {
            host("${address.bucket}.${address.endpoint.host}")
        }
    }.build()

    init {
        require(accessKey.isNotBlank() && secretKey.isNotBlank()) { "S3 access key and secret key are required" }
        require(prefix.split('/').none { it == "." || it == ".." }) { "Invalid S3 prefix" }
    }

    fun url(path: String = ""): HttpUrl {
        if (path.isEmpty()) return bucketUrl
        val segments = path.split('/')
        require(segments.none { it == "." || it == ".." }) { "Invalid S3 object path" }
        return bucketUrl.newBuilder().apply {
            segments.forEach { addEncodedPathSegment(encodeS3(it)) }
        }.build()
    }

    data class Address(val endpoint: HttpUrl, val bucket: String, val region: String, val pathStyle: Boolean)

    companion object {
        fun parseAddress(rawEndpoint: String, rawBucket: String, rawRegion: String, pathStyle: Boolean): Address {
            val text = rawEndpoint.trim()
            val input = (if ("://" in text) text else "https://$text").toHttpUrlOrNull()
            require(input != null && input.username.isEmpty() && input.password.isEmpty() &&
                input.query == null && input.fragment == null
            ) { "Enter a valid S3 endpoint URL without credentials, query or fragment" }
            val host = input.host
            val paths = input.pathSegments.filter { it.isNotBlank() }
            var bucket = rawBucket.trim().trim('/')
            var resolvedHost = host
            var endpointPath = input.encodedPath.trimEnd('/').ifEmpty { "/" }
            var usePathStyle = pathStyle
            val aws = awsEndpoint.matchEntire(host)
            if (host == "catalog.cloudflarestorage.com" && paths.size == 2) {
                resolvedHost = "${paths[0]}.r2.cloudflarestorage.com"
                if (bucket.isBlank()) bucket = paths[1]
                endpointPath = "/"
                usePathStyle = true
            } else if (aws?.groupValues?.get(1)?.isNotEmpty() == true) {
                if (bucket.isBlank()) bucket = aws.groupValues[1]
                resolvedHost = aws.groupValues[2]
                endpointPath = "/"
            } else if (paths.size == 1 && (bucket.isBlank() || bucket == paths[0])) {
                if (bucket.isBlank()) bucket = paths[0]
                endpointPath = "/"
            }
            require(bucketName.matches(bucket) && bucket != "." && bucket != "..") {
                "Enter a valid S3 bucket name"
            }
            val region = rawRegion.trim().ifBlank {
                if (resolvedHost.endsWith(".r2.cloudflarestorage.com")) "auto"
                else aws?.groupValues?.get(3).orEmpty().ifBlank { "us-east-1" }
            }
            require(regionName.matches(region)) { "Invalid S3 region" }
            return Address(input.newBuilder().host(resolvedHost).encodedPath(endpointPath).build(), bucket, region, usePathStyle)
        }

        private val awsEndpoint = Regex("""(?:(.+)\.)?(s3(?:[.-](?:dualstack\.)?([a-z]{2}(?:-[a-z0-9]+)+-[0-9]+))?\.amazonaws\.com(?:\.cn)?)""")
        private val bucketName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,254}")
        private val regionName = Regex("[a-zA-Z0-9-]+")
    }
}

internal fun encodeS3(value: String): String = buildString {
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        val code = byte.toInt() and 0xff
        val char = code.toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") {
            append(char)
        } else {
            append('%')
            append("0123456789ABCDEF"[code ushr 4])
            append("0123456789ABCDEF"[code and 0x0f])
        }
    }
}
