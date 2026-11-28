package io.legado.app.lib.webdav

import io.legado.app.lib.cloud.cloudCall
import io.legado.app.lib.cloud.cloudHttpClient
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import java.net.ProtocolException

internal fun HttpUrl.sameWebDavOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

/** DAV redirects must preserve the verb, body and version preconditions of a write. */
internal suspend fun executeWebDavRequest(initial: Request, credentialHeader: String = "Authorization"): Response {
    var request = initial
    var redirects = 0
    while (true) {
        val response = cloudHttpClient.cloudCall(request)
        when (response.code) {
            301, 302, 303, 307, 308 -> Unit
            else -> return response
        }
        val next = response.header("Location")?.let(request.url::resolve) ?: return response
        response.close()
        if (++redirects > 20 || next.scheme != initial.url.scheme) {
            throw ProtocolException("WebDAV 重定向次数过多或协议发生变化")
        }
        val sameOrigin = initial.url.sameWebDavOrigin(next)
        if (initial.method != "GET" && (!sameOrigin || response.code == 303 || initial.body?.isOneShot() == true)) {
            throw ProtocolException("无法安全重发 WebDAV ${initial.method} 请求")
        }
        request = request.newBuilder().url(next).apply {
            if (!sameOrigin) {
                removeHeader("Authorization")
                removeHeader(credentialHeader)
            }
        }.build()
    }
}
