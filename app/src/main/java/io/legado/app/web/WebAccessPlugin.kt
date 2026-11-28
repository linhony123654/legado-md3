package io.legado.app.web

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*

private val entryPages = setOf(
    "/", "/index.html", "/vue/", "/vue/index.html",
    "/uploadBook/", "/uploadBook/index.html", "/help/", "/help/index.html",
)

internal fun Application.requireWebAccess(access: WebAccessSession, socket: Boolean = false) {
    intercept(ApplicationCallPipeline.Plugins) {
        // A ticket comes only from a logged-in HTTP call. Browsers cannot supply
        // an Authorization header in the WebSocket constructor on the second port.
        val headers = call.request.headers
        if (socket) {
            val protocols = headers[HttpHeaders.SecWebSocketProtocol]?.split(',')?.map(String::trim)
            if (protocols?.size == 2 && protocols[0] == "legado" && access.consumeSocketTicket(protocols[1])) {
                call.response.header(HttpHeaders.SecWebSocketProtocol, "legado")
                return@intercept
            }
        }
        val landingNavigation = !socket && call.request.httpMethod == HttpMethod.Get &&
            call.request.path() in entryPages && headers["Sec-Fetch-Mode"] == "navigate"
        if (!landingNavigation && !WebAccessSession.permitsRequest(
                headers[HttpHeaders.Origin], headers[HttpHeaders.Host], headers["Sec-Fetch-Site"]
            )) {
            call.respond(HttpStatusCode.Forbidden)
            finish()
        } else if (!access.acceptsLogin(headers[HttpHeaders.Authorization])) {
            call.response.header(HttpHeaders.WWWAuthenticate, "Basic realm=\"Legado Web (see phone)\"")
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.Unauthorized)
            finish()
        }
    }
}
