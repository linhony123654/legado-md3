package io.legado.app.web

import io.legado.app.api.ReturnData
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Write ordering for paired readers. A token belongs to one browser session and one book. */
internal class WebProgressSessions(private val capacity: Int = 128) {
    private data class Stream(val client: String, val bookUrl: String, var lastSequence: Long = 0)

    private val mutex = Mutex()
    private val streams = LinkedHashMap<String, Stream>(16, 0.75f, true)

    suspend fun open(client: String, bookUrl: String): String = mutex.withLock {
        require(client.matches(clientFormat))
        val existing = streams.entries.firstOrNull { it.value.client == client && it.value.bookUrl == bookUrl }?.key
        if (existing != null) {
            streams.getValue(existing) // Refresh the access order.
            return@withLock existing
        }
        if (streams.size >= capacity) streams.remove(streams.keys.first())
        UUID.randomUUID().toString().also { streams[it] = Stream(client, bookUrl) }
    }

    suspend fun apply(token: String, url: String, sequence: Long, write: suspend (committed: () -> Unit) -> ReturnData): ReturnData =
        mutex.withLock {
            val stream = streams[token]
            if (stream == null || stream.bookUrl != url) return@withLock ReturnData().setErrorMsg("阅读会话已失效，请重新打开书籍")
            if (sequence <= stream.lastSequence) return@withLock ReturnData().setData("")
            // Finish this short Room write and its reader notification even if the browser
            // disconnects after commit. No other stream write can interleave these effects.
            withContext(NonCancellable) {
                write { stream.lastSequence = sequence }
            }
        }

    private companion object {
        val clientFormat = Regex("[0-9a-f]{32}")
    }
}
