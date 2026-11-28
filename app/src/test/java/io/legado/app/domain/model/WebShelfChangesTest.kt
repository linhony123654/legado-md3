package io.legado.app.domain.model

import io.legado.app.data.entities.Book
import io.legado.app.data.repository.mergeWebShelfBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebShelfChangesTest {
    private val book = WebShelfBook("https://example.org/书", "https://example.org", "雨夜")
    private val original = WebShelfRecord(id = book.id, book = book)

    @Test
    fun recordIdsUsePortableLowercaseSha256() {
        assertEquals("2e2b55c565753a18b479e0de227461b0d9fd421077330e96d9fca79916874a70", book.id)
    }

    @Test
    fun projectsLocalAddsAndDeletesAgainstLastServerRevision() {
        val removed = webShelfChanges(mapOf(book.id to original), emptyMap(), mapOf(book.id to 17))
        assertEquals(listOf(WebShelfRecord(book.id, 17, deleted = true)), removed)
        assertEquals(listOf(original.copy(revision = 18)),
            webShelfChanges(emptyMap(), mapOf(book.id to original), mapOf(book.id to 18)))
    }

    @Test
    fun keepsAnEditMadeWhileAnAcceptedUploadWasInFlight() {
        val edited = original.copy(book = book.copy(groups = listOf("group-1")))
        assertTrue(deferWebShelfRecord(original, edited, original.copy(revision = 21), 17))
        assertFalse(deferWebShelfRecord(original, edited,
            WebShelfRecord(book.id, 22, deleted = true), 17))
    }

    @Test
    fun changingSharedMembershipKeepsLocalMetadataAndProgress() {
        val existing = Book(bookUrl = book.bookUrl, origin = book.origin, name = book.name,
            intro = "序".repeat(6000), coverUrl = "data:cover", tocUrl = "native:t", group = 9,
            durChapterIndex = 8, durChapterPos = 71)
        val merged = mergeWebShelfBook(existing, book, managedMask = 3, group = 2)
        assertEquals(existing.copy(group = 10), merged)
    }
}
