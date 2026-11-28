package io.legado.app.domain.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebReadingMarkSyncTest {
    @Test
    fun theShelfResponseKeepsTheDeviceMarkPermission() {
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString<WebShelfSnapshot>("""{"revision":12,"markSync":true}""")
        val roundTrip = json.parseToJsonElement(json.encodeToString(decoded)).jsonObject
        assertTrue(roundTrip["markSync"]?.jsonPrimitive?.boolean == true)
        assertFalse(json.decodeFromString<WebShelfSnapshot>("""{"revision":12}""").markSync)
    }

    @Test
    fun pullingConcurrentEditsAndDeletionsPreservesTheLocalCopy() {
        val previous = WebMarkBaseline("book", "old", 2, "synced")
        val remote = record("new", 3)
        val diverged = reconcileWebMark(previous, "phone draft", remote, "web draft")
        assertFalse(diverged.apply)
        assertTrue(diverged.baseline.conflict)
        assertEquals("phone draft", diverged.baseline.localHash)
        assertEquals("new", diverged.baseline.revision)

        val deletion = remote.copy(revision = "removed", version = 4, mark = null)
        val stillDiverged = reconcileWebMark(diverged.baseline, "phone draft", deletion, null)
        assertFalse(stillDiverged.apply)
        assertTrue(stillDiverged.baseline.conflict)
        assertEquals("removed", stillDiverged.baseline.revision)
    }

    @Test
    fun anUntouchedCopyFollowsConfirmedRemoteChanges() {
        val previous = WebMarkBaseline("book", "old", 2, "synced")
        val new = reconcileWebMark(previous, "synced", record("new", 3), "web draft")
        assertTrue(new.apply)
        assertEquals("web draft", new.baseline.localHash)
        val deleted = reconcileWebMark(new.baseline, "web draft", record("deleted", 4).copy(mark = null), null)
        assertTrue(deleted.apply)
        assertNull(deleted.baseline.localHash)
    }

    @Test
    fun aRestoredOlderRevisionAndAnInFlightLocalEditKeepTheirData() {
        val previous = WebMarkBaseline("book", "seen", 3, "synced")
        val restored = reconcileWebMark(previous, "synced", record("restored", 2), "older version")
        assertFalse(restored.apply)
        assertTrue(restored.baseline.conflict)
        val inFlight = reconcileWebMark(previous, "just edited", record("seen", 3), "synced")
        assertFalse(inFlight.apply)
        assertEquals(previous, inFlight.baseline)
        val resolution = previous.copy(localHash = "conflicted", conflict = true)
        val editedDuringPull = reconcileWebMark(resolution, "reviewed on phone", record("seen", 3), "synced")
        assertEquals(resolution, editedDuringPull.baseline)
    }

    @Test
    fun aSyncAppliesTheRemoteNoteAndKeepsTheExistingNativeLocation() {
        val native = WebReadingMark(time = 12, bookText = "Adjusted excerpt", chapterPos = 32, content = "Old note")
        val received = native.copy(bookText = "Original excerpt", chapterPos = 21, content = "New note")
        assertEquals(native.copy(content = "New note"), mergeWebMark(received, native))
        assertEquals(received, mergeWebMark(received, null))
    }

    private fun record(revision: String, version: Int) = WebReadingMarkRecord(
        key = "bookmark:12", bookId = "book", revision = revision, version = version, mark = WebReadingMark(time = 12),
    )
}
