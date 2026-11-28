package io.legado.app.data.dao

import android.app.Application
import androidx.room.Room
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PreviousContentChaptersQueryTest {
    @Test
    fun recapLimitsReadableChaptersWhileCharacterHistoryIncludesAllEarlierChapters() {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            for (book in listOf("target", "other")) {
                db.bookDao.insert(Book(bookUrl = book))
                for (index in 0..8) {
                    db.bookChapterDao.insert(BookChapter(
                        bookUrl = book, url = "$book/$index", index = index, isVolume = index == 5 || index == 7,
                    ))
                }
            }
            val chapters = db.bookChapterDao
            val recent = chapters.getPreviousContentChapters("target", beforeIndex = 8, limit = 3)
            assertEquals(listOf("target/6", "target/4", "target/3"), recent.map { it.url })
            assertEquals(listOf(6, 4, 3, 2, 1, 0), chapters.getPreviousContentChapters("target", 8).map { it.index })
            assertTrue(chapters.getPreviousContentChapters("target", beforeIndex = 0, limit = 3).isEmpty())
        } finally {
            db.close()
        }
    }
}
