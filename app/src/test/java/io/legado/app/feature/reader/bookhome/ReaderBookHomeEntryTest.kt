package io.legado.app.feature.reader.bookhome

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderBookHomeEntryTest {
    @Test
    fun opensTheCoverAtTheStartForBothCurrentAndLegacyTextBooks() {
        assertTrue(Book(type = BookType.text).shouldOpenReaderBookHome())
        assertTrue(Book(type = 0).shouldOpenReaderBookHome())
        assertTrue(Book(type = BookType.local or BookType.text, originName = "novel.txt").shouldOpenReaderBookHome())
    }

    @Test
    fun savedChapterOrPositionResumesTheReaderDirectly() {
        assertFalse(Book(durChapterIndex = 1).shouldOpenReaderBookHome())
        assertFalse(Book(durChapterPos = 72).shouldOpenReaderBookHome())
        assertTrue(Book(durChapterPos = 72).supportsReaderBookHome)
    }

    @Test
    fun doesNotCaptureNonTextDestinations() {
        assertFalse(Book(type = BookType.audio).shouldOpenReaderBookHome())
        assertFalse(Book(type = BookType.video).shouldOpenReaderBookHome())
        assertFalse(Book(type = BookType.image).shouldOpenReaderBookHome())
        assertFalse(Book(type = BookType.webFile).shouldOpenReaderBookHome())
        assertFalse(Book(type = BookType.local, originName = "comic.cbz").shouldOpenReaderBookHome())
    }
}
