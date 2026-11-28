package io.legado.app.data.repository

import android.app.Application
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.room.Room
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.domain.model.AiToolCall
import io.legado.app.help.config.AppConfigStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AiToolRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: AiToolRepository

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        AppConfigStore.init(app)
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AiToolRepository(
            bookDao = database.bookDao,
            bookChapterDao = database.bookChapterDao,
            bookmarkDao = database.bookmarkDao,
            readRecordDao = database.readRecordDao,
            aiArtifactDao = database.aiArtifactDao,
            aiMemoryGateway = AiMemoryRepository(database.aiMemoryDao),
            bookKnowledgeGateway = BookKnowledgeRepository(database.bookKnowledgeDao),
            privateAccessGateway = PrivateAccessRepository(app, SettingsRepository()),
            bookGroupDao = database.bookGroupDao,
            bookMarkingDao = database.bookMarkingDao,
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `disabled tools remain visible in the catalog but cannot be invoked`() = runBlocking {
        val disabled = setOf("get_recent_notes", "list_book_groups")
        assertEquals(repository.toolCatalog(), repository.availableTools())
        disabled.map { tool ->
            async {
                repository.updateSettings { it.copy(disabledTools = it.disabledTools + tool) }
            }
        }.awaitAll()

        val key = stringSetPreferencesKey("aiDisabledTools")
        val persisted = withTimeout(5_000) {
            RuntimeEnvironment.getApplication().dataStore.data.first { it[key] == disabled }
        }
        assertEquals(disabled, persisted[key])
        assertEquals(disabled, repository.settings.first().disabledTools)
        assertTrue(repository.toolCatalog().map { it.name }.containsAll(disabled))
        assertFalse(repository.availableTools().any { it.name in disabled })
        assertTrue(execute("get_recent_notes").has("error"))
        repository.updateSettings { it.copy(disabledTools = it.disabledTools - "get_recent_notes") }
        assertTrue(execute("get_recent_notes").has("notes"))
        assertFalse(repository.availableTools().any { it.name == "list_book_groups" })
    }

    @Test
    fun `groups progress and notes respect locked books and read current local data`() = runBlocking {
        AppConfigStore.putAllAndAwait(mapOf(LocalPreferencesKeys.PRIVATE_ENABLED.name to true))
        val publicBook = Book(
            bookUrl = "https://example.test/public", name = "Public novel", author = "Writer",
            group = 1, durChapterIndex = 4, durChapterTitle = "The road", durChapterPos = 321,
            totalChapterNum = 18, durChapterTime = 500,
        )
        val privateBook = Book(
            bookUrl = "https://example.test/private", name = "Private novel", author = "Writer",
            group = 3,
        )
        database.bookGroupDao.insert(
            BookGroup(groupId = 1, groupName = "Novels"),
            BookGroup(groupId = 2, groupName = "Private shelf", isPrivate = true),
        )
        database.bookDao.insert(publicBook, privateBook)
        database.readRecordDao.insert(
            ReadRecord(bookName = publicBook.name, bookAuthor = publicBook.author, readTime = 50_000),
        )
        database.bookMarkingDao.insert(
            note("public-new", publicBook, time = 200),
            note("public-old", publicBook, time = 100),
            note("private-new", privateBook, time = 300).copy(bookAuthor = ""),
        )

        val groups = execute("list_book_groups").getAsJsonArray("groups")
        assertEquals(listOf("Novels"), groups.map { it.asJsonObject["name"].asString })
        val books = execute("search_books", """{"groupId":"1"}""").getAsJsonArray("books")
        assertEquals(listOf(publicBook.name), books.map { it.asJsonObject["name"].asString })
        assertTrue(execute("search_books", """{"groupId":"2"}""").has("error"))

        val progress = execute("get_reading_progress", """{"bookUrl":"${publicBook.bookUrl}"}""")
        assertEquals(4, progress["currentChapterIndex"].asInt)
        assertEquals(321, progress["chapterCharacterOffset"].asInt)
        assertEquals(50_000L, progress["readTimeMillis"].asLong)
        assertTrue(execute("get_reading_progress", """{"bookUrl":"${privateBook.bookUrl}"}""").has("error"))
        assertTrue(execute("get_reading_progress", """{"bookUrl":"missing"}""").has("error"))

        val notes = execute("get_recent_notes", """{"query":"exCERpt"}""").getAsJsonArray("notes")
        assertEquals(
            listOf("public-new", "public-old"),
            notes.map { it.asJsonObject["note"].asString },
        )
        assertEquals("Excerpt", notes[0].asJsonObject["text"].asString)
    }

    @Test
    fun `mixed public and locked sources keep shared reading time out of progress and statistics`() = runBlocking {
        AppConfigStore.putAllAndAwait(mapOf(LocalPreferencesKeys.PRIVATE_ENABLED.name to true))
        val visibleBook = Book(bookUrl = "https://example.test/public", name = "Shared story", author = "Same Writer", durChapterPos = 12)
        val locked = visibleBook.copy(bookUrl = "https://example.test/locked", name = " Shared\u00a0 story ",
            author = "Same\u0085Writer", isPrivate = true)
        val other = visibleBook.copy(bookUrl = "https://example.test/other", author = "Different writer")
        database.bookDao.insert(visibleBook, locked, other)
        for ((book, time) in listOf(visibleBook to 900L, other to 120L)) {
            database.readRecordDao.insert(ReadRecord(bookName = book.name, bookAuthor = book.author, readTime = time))
            database.readRecordDao.insertDetail(ReadRecordDetail(bookName = book.name, bookAuthor = book.author,
                date = "2026-11-01", readTime = time))
        }
        val progress = execute("get_reading_progress", """{"bookUrl":"${visibleBook.bookUrl}"}""")
        assertEquals(12, progress["chapterCharacterOffset"].asInt)
        assertTrue(progress["readTimeMillis"]?.isJsonNull != false)
        val stats = execute("get_reading_stats")
        assertEquals(120L, stats["totalReadTimeMillis"].asLong)
        for (key in listOf("recentRecords", "dailyDetails")) {
            assertEquals(listOf(other.author), stats[key].asJsonArray.map { it.asJsonObject["bookAuthor"].asString })
        }
        database.bookDao.setBooksPrivate(setOf(locked.bookUrl), false)
        assertEquals(900L, execute("get_reading_progress", """{"bookUrl":"${visibleBook.bookUrl}"}""")["readTimeMillis"].asLong)
    }

    private suspend fun execute(tool: String, args: String = "{}"): JsonObject =
        JsonParser.parseString(repository.execute(AiToolCall("test", tool, args)).content).asJsonObject

    private fun note(id: String, book: Book, time: Long) = BookMarking(
        id = id, bookUrl = book.bookUrl, bookName = book.name, bookAuthor = book.author,
        chapterIndex = 0, anchorJson = """{"selectedText":"Excerpt"}""",
        note = id, updatedAt = time,
    )
}
