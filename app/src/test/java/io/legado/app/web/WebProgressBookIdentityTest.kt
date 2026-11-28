package io.legado.app.web

import android.app.Application
import com.google.gson.JsonObject
import io.legado.app.api.controller.BookController
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class WebProgressBookIdentityTest {
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val first = Book(name = "Shared title", author = "", bookUrl = "https://example.org/one")
    private val second = first.copy(bookUrl = "https://example.org/two")

    @Before
    fun setUp() {
        val application: Application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        fixture = InMemoryAppDatabaseFixture(application)
        appDb.bookDao.insert(first)
    }

    @After
    fun tearDown() = fixture.close()

    private fun payload() = JsonObject().apply {
        addProperty("name", first.name)
        addProperty("author", first.author)
        addProperty("durChapterIndex", 2)
        addProperty("durChapterPos", 7)
        addProperty("durChapterTime", 9)
        addProperty("durChapterTitle", "Chapter 3")
    }

    @Test
    fun exactUrlChoosesOnlySelectedEditionAndCannotFallBack() = runBlocking {
        appDb.bookDao.insert(second)
        val valid = payload().apply { addProperty("url", second.bookUrl) }
        assertTrue(BookController.saveBookProgress(valid.toString()).isSuccess)
        assertEquals(7, appDb.bookDao.getBook(second.bookUrl)!!.durChapterPos)
        listOf(
            payload(),
            payload().apply { addProperty("url", "https://example.org/missing") },
            payload().apply { addProperty("url", first.bookUrl); addProperty("name", "Other title") },
            payload().apply { addProperty("url", first.bookUrl); addProperty("bookUrl", second.bookUrl) },
        ).forEach { assertFalse(BookController.saveBookProgress(it.toString()).isSuccess) }
        assertEquals(first.durChapterPos, appDb.bookDao.getBook(first.bookUrl)!!.durChapterPos)
    }

    @Test
    fun legacySaveRequiresUniquePublicBookAndMissingIdentityField() = runBlocking {
        for (invalid in listOf("null", "\"\"", "[]", "false")) {
            val body = payload().apply { add("url", com.google.gson.JsonParser.parseString(invalid)) }
            assertFalse(BookController.saveBookProgress(body.toString()).isSuccess)
        }
        assertTrue(BookController.saveBookProgress(payload().toString()).isSuccess)
        appDb.bookDao.insert(second.copy(isPrivate = true))
        val ambiguous = payload().apply { addProperty("durChapterPos", 42) }
        assertFalse(BookController.saveBookProgress(ambiguous.toString()).isSuccess)
        ambiguous.addProperty("url", second.bookUrl)
        assertFalse(BookController.saveBookProgress(ambiguous.toString()).isSuccess)
        assertEquals(7, appDb.bookDao.getBook(first.bookUrl)!!.durChapterPos)
        assertEquals(second.durChapterPos, appDb.bookDao.getBook(second.bookUrl)!!.durChapterPos)
    }

    @Test
    fun olderAndRepeatedSavesCannotMoveTheBookButLaterRewindCan() = runBlocking {
        val sessions = WebProgressSessions()
        val token = sessions.open("a".repeat(32), first.bookUrl)
        val other = sessions.open("b".repeat(32), first.bookUrl)
        suspend fun save(session: String, sequence: Long, offset: Int, time: Long): Boolean {
            val body = payload().apply {
                addProperty("url", first.bookUrl)
                addProperty("progressSession", session)
                addProperty("progressSequence", sequence)
                addProperty("durChapterPos", offset)
                addProperty("durChapterTime", time)
            }
            return BookController.saveBookProgress(body.toString(), sessions).isSuccess
        }
        fun position() = appDb.bookDao.getBook(first.bookUrl)!!.durChapterPos
        assertTrue(save(token, 2, 82, 10))
        assertTrue(save(token, 1, 42, 99))
        assertTrue(save(token, 2, 18, 101))
        assertEquals(82, position())
        assertTrue(save(other, 1, 7, 1))
        assertEquals(7, position())
        assertTrue(save(token, 1, 42, 1000))
        assertEquals(7, position())
        assertEquals(token, sessions.open("a".repeat(32), first.bookUrl))
        assertTrue(save(token, 3, 2, 5))
        assertEquals(2, position())
    }

    @Test
    fun rejectedOrForgedOrderMetadataCannotFallBackToLegacySave() = runBlocking {
        val sessions = WebProgressSessions(1)
        val old = sessions.open("a".repeat(32), first.bookUrl)
        val current = sessions.open("b".repeat(32), first.bookUrl)
        suspend fun submit(edit: JsonObject.() -> Unit): Boolean {
            val body = payload().apply { addProperty("url", first.bookUrl); edit() }
            return BookController.saveBookProgress(body.toString(), sessions).isSuccess
        }
        assertFalse(submit { addProperty("progressSession", old); addProperty("progressSequence", 1) })
        assertFalse(submit { addProperty("progressSession", current) })
        assertFalse(submit { addProperty("progressSequence", 1) })
        assertFalse(submit { addProperty("progressSession", current); addProperty("progressSequence", 1.5) })
        assertFalse(submit {
            addProperty("progressSession", current); addProperty("progressSequence", 4); addProperty("name", "Wrong")
        })
        assertTrue(submit { addProperty("progressSession", current); addProperty("progressSequence", 4) })
        assertEquals(7, appDb.bookDao.getBook(first.bookUrl)!!.durChapterPos)
    }
}
