package io.legado.app.web

import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class WebAccessSession(
    private val nowMillis: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
) {
    // Avoid ambiguous letters/digits when entering the password on another device.
    val password = buildString {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        repeat(16) { append(alphabet[random.nextInt(alphabet.length)]) }
    }
    private val basicCredentials = Base64.getEncoder().encode("legado:$password".toByteArray())
    private val socketTickets = linkedMapOf<String, Long>()

    fun acceptsLogin(header: String?): Boolean = header != null &&
        header.startsWith("Basic ", ignoreCase = true) &&
        MessageDigest.isEqual(basicCredentials, header.substring(6).toByteArray())

    @Synchronized
    fun issueSocketTicket(): String {
        val now = nowMillis()
        socketTickets.entries.removeAll { it.value <= now }
        if (socketTickets.size >= 128) socketTickets.remove(socketTickets.keys.first())
        return UUID.randomUUID().toString().also { socketTickets[it] = now + 60_000 }
    }

    @Synchronized
    fun consumeSocketTicket(ticket: String?): Boolean {
        val expires = socketTickets.remove(ticket) ?: return false
        return expires > nowMillis()
    }

    companion object {
        fun permitsRequest(origin: String?, host: String?, fetchSite: String?): Boolean {
            if (fetchSite == "cross-site" || fetchSite == "same-site") return false
            if (origin == null) return true
            val uri = runCatching { URI(origin) }.getOrNull() ?: return false
            return (uri.scheme == "http" || uri.scheme == "https") && uri.host != null &&
                uri.rawAuthority.equals(host, ignoreCase = true)
        }
    }
}
