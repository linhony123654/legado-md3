package io.legado.app.web

import io.legado.app.api.ReturnData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WebProgressSessionsTest {
    @Test
    fun writesAndTheirEffectsFinishInOrderAndDuplicateRequestsHaveNoEffects() = runBlocking {
        val sessions = WebProgressSessions()
        val token = sessions.open("a".repeat(32), "book")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val effects = mutableListOf<Long>()
        val newer = async {
            sessions.apply(token, "book", 8) { committed ->
                entered.complete(Unit)
                release.await()
                committed()
                effects += 8L
                ReturnData().setData("")
            }
        }
        entered.await()
        val stale = async { sessions.apply(token, "book", 7) { error("stale effects") } }
        release.complete(Unit)
        newer.await()
        stale.await()
        sessions.apply(token, "book", 8) { error("duplicate effects") }
        assertFalse(sessions.apply(token, "another book", 9) { error("wrong book") }.isSuccess)
        sessions.apply(token, "book", 9) { committed -> committed(); effects += 9L; ReturnData().setData("") }
        assertEquals(listOf(8L, 9L), effects)
    }
}
