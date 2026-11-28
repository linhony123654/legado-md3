package io.legado.app.domain.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebShelfBookOrderTest {
    @Test
    fun negotiatedBookOrderSurvivesShelfResponseDecoding() {
        val json = Json { ignoreUnknownKeys = true }
        val response = json.parseToJsonElement(
            """{"revision":12,"bookOrder":{"revision":"rank-revision","arranged":true,"books":["a","b"]}}""",
        )
        val snapshot = json.decodeFromString<WebShelfSnapshot>(response.toString())
        val roundTrip = json.parseToJsonElement(json.encodeToString(snapshot))
        assertEquals(response.jsonObject["bookOrder"], roundTrip.jsonObject["bookOrder"])
        assertNull(json.decodeFromString<WebShelfSnapshot>("""{"revision":12,"records":[]}""").bookOrder)
    }

    @Test
    fun firstSyncSeedsOnlySharedBooksWhenServerHasNoManualOrder() {
        val remote = order("c", "b", "a").copy(arranged = false)
        val local = listOf("a", "local-only", "b")
        assertEquals(listOf("a", "b"), webShelfOrderEdit(null, local, remote).books)
        assertEquals(WebShelfOrderEdit(), webShelfOrderEdit(null, local, remote.copy(arranged = true)))
        assertEquals(WebShelfOrderEdit(), webShelfOrderEdit(null, listOf("a"), remote))
    }

    @Test
    fun localMoveKeepsAnIndependentRemoteMoveAndNewBooks() {
        val previous = baseline("a", "b", "c", "d")
        val remote = order("a", "b", "d", "new", "c")
        val move = webShelfOrderEdit(previous, listOf("b", "a", "c", "d", "native"), remote)
        assertEquals(WebShelfOrderEdit(listOf("b", "a")), move)
        assertEquals(WebShelfOrderEdit(), webShelfOrderEdit(previous, listOf("a", "b", "d", "new"), remote))
    }

    @Test
    fun overlappingRemoteMoveUsesTheServerOrderAndReportsConflict() {
        val previous = baseline("a", "b", "c")
        val local = listOf("b", "c", "a")
        assertEquals(WebShelfOrderEdit(conflict = true), webShelfOrderEdit(previous, local, order("c", "a", "b")))
        assertEquals(WebShelfOrderEdit(), webShelfOrderEdit(previous, local, order(*local.toTypedArray())))
    }

    @Test
    fun remoteOrderKeepsPrivateAndUnsharedSlotsAndDetectsAnInFlightEdit() {
        val native = listOf("a" to "Atlas", null to "Private", "b" to "Birch", "other" to "Native", "c" to "Cedar")
        val before = native.mapNotNull { it.first }
        val afterImport = listOf("a", "b", "other", "new", "c")
        assertFalse(relativeWebShelfOrderChanged(before, afterImport))
        assertTrue(relativeWebShelfOrderChanged(before, listOf("c", "a", "b", "other")))
        val applied = applyWebShelfOrder(native, listOf("c", "remote-only", "a", "b"))
        assertEquals(listOf("Cedar", "Private", "Atlas", "Native", "Birch"), applied.map { it.second })
    }

    private fun order(vararg ids: String) = WebShelfBookOrder(ids.joinToString(), true, ids.toList())
    private fun baseline(vararg ids: String) = WebShelfOrderState(order(*ids), ids.toList())
}
