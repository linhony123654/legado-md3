package io.legado.app.web

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class WebAccessSessionTest {
    @Test fun onlyCurrentServiceCredentialsGrantAccess() {
        val session = WebAccessSession()
        fun basic(password: String) = "Basic " + Base64.getEncoder()
            .encodeToString("legado:$password".toByteArray())
        assertFalse(session.acceptsLogin(null))
        assertFalse(session.acceptsLogin(basic("invalid")))
        assertTrue(session.acceptsLogin(basic(session.password)))
        assertFalse(WebAccessSession().acceptsLogin(basic(session.password)))
    }

    @Test fun socketTicketsAreSingleUseAndExpireOnTheMonotonicClock() {
        var time = 0L
        val session = WebAccessSession { time }
        val ticket = session.issueSocketTicket()
        assertFalse(WebAccessSession().consumeSocketTicket(ticket))
        assertTrue(session.consumeSocketTicket(ticket))
        assertFalse(session.consumeSocketTicket(ticket))
        val expired = session.issueSocketTicket()
        time += 61_000
        assertFalse(session.consumeSocketTicket(expired))
    }

    @Test fun browserCredentialsAreLimitedToTheServingOrigin() {
        assertTrue(WebAccessSession.permitsRequest("http://reader:1122", "reader:1122", "same-origin"))
        assertTrue(WebAccessSession.permitsRequest(null, "reader:1122", null))
        assertFalse(WebAccessSession.permitsRequest("http://reader:1123", "reader:1122", null))
        assertFalse(WebAccessSession.permitsRequest(null, "reader:1122", "cross-site"))
        assertFalse(WebAccessSession.permitsRequest("null", "reader:1122", null))
    }
}
