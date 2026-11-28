package io.legado.app.web

import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WebAccessRoutesTest {
    @Test fun gateRunsBeforeRoutesOnBothListeners() = runBlocking {
        val access = WebAccessSession()
        val login = "Basic " + Base64.getEncoder().encodeToString("legado:${access.password}".toByteArray())
        val client = OkHttpClient()
        for (socket in listOf(false, true)) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                requireWebAccess(access, socket)
                routing { get("/status") { call.respondText("ready") } }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().single().port
                fun status(ticket: String? = null, auth: String? = null): Int {
                    val request = Request.Builder().url("http://127.0.0.1:$port/status")
                    if (auth != null) request.header("Authorization", auth)
                    if (ticket != null) request.header("Sec-WebSocket-Protocol", "legado, $ticket")
                    return client.newCall(request.build()).execute().use { it.code }
                }
                assertEquals(401, status())
                assertEquals(200, status(auth = login))
                val ticket = access.issueSocketTicket()
                assertEquals(if (socket) 200 else 401, status(ticket = ticket))
                assertEquals(401, status(ticket = ticket))
            } finally {
                server.stop(0, 1000)
            }
        }
    }
}
