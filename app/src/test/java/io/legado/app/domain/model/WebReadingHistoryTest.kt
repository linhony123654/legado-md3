package io.legado.app.domain.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebReadingHistoryTest {
    @Test
    fun shelfResponsePreservesTheOptionalHistoryCapability() {
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString<WebShelfSnapshot>("""{"revision":9,"historySync":true}""")
        val encoded = json.parseToJsonElement(json.encodeToString(decoded)).jsonObject
        assertTrue(encoded["historySync"]?.jsonPrimitive?.boolean == true)
        assertFalse(json.decodeFromString<WebShelfSnapshot>("""{"revision":9}""").historySync)
    }

    @Test
    fun aManualScanAndAMissingServerCheckpointReplaySavedSessions() {
        val finished = WebReadingHistoryCursor("shelf", 400, "server-receipt", true)
        assertEquals(finished, finished.forScope("shelf", 480, rescan = false))
        val rescan = finished.forScope("shelf", 480, rescan = true)
        assertEquals(WebReadingHistoryCursor("shelf", 0, "server-receipt"), rescan)
        assertEquals(rescan.copy(after = 96), rescan.copy(after = 96).forScope("shelf", 480, rescan = true))
        assertEquals(WebReadingHistoryCursor("new-scope", checkpoint = "server-receipt"),
            finished.forScope("new-scope", 480, rescan = false))
        assertEquals(WebReadingHistoryCursor("shelf"), finished.rewind())
    }

    @Test
    fun sharedReadingReportAndHistoryPreserveExactIntervals() {
        val json = Json { ignoreUnknownKeys = true }
        val report = json.decodeFromString<WebReadingReport>("""{
            "period":"day","durationMs":120000,"readingDays":1,"bookCount":1,
            "buckets":[{"date":"2025-07-10","durationMs":120000}],
            "books":[{"key":"edition","bookId":"shared-book","name":"Shared novel","author":"Writer","durationMs":120000}]
        }""")
        val page = json.decodeFromString<WebReadingHistoryPage>("""{
            "items":[{"id":"web:browser-1","name":"Shared novel","author":"Writer","origin":"web",
            "startMs":1752105600000,"endMs":1752105660012,"chapter":2}],"next":"1752105600000:web:browser-1"
        }""")
        assertEquals(120000L, report.buckets.single().durationMs)
        assertEquals("Shared novel", report.books.single().name)
        assertEquals(1, report.bookCount)
        assertEquals("web", page.items.single().origin)
        assertEquals(60012L, page.items.single().endMs - page.items.single().startMs)
        assertEquals("1752105600000:web:browser-1", page.next)
        assertEquals(null, json.decodeFromString<WebReadingHistoryPage>("""{"items":[]}""").next)
    }
}
