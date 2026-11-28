package io.legado.app.data.repository

import android.app.Application
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import io.legado.app.data.AppDatabase
import io.legado.app.domain.model.WebShelfBook
import io.legado.app.domain.model.WebShelfGroup
import io.legado.app.domain.model.WebShelfRecord
import io.legado.app.domain.model.WebShelfSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class WebShelfRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var db: AppDatabase
    private lateinit var repo: WebShelfRepository
    private val queries = ConcurrentLinkedQueue<String>()
    private var latest = WebShelfSnapshot()
    private var onPoll: () -> Unit = {}
    private val posts = mutableListOf<String>()

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(object : RoomDatabase.QueryCallback {
                override fun onQuery(sqlQuery: String, bindArgs: List<Any?>) {
                    queries.add(sqlQuery)
                }
            }, Executor { it.run() })
            .build()
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = folder.root
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            request.body?.let { body ->
                val buffer = Buffer()
                body.writeTo(buffer)
                posts += buffer.readUtf8()
                onPoll()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(Json.encodeToString(latest).toResponseBody("application/json".toMediaType())).build()
        }.build()
        repo = WebShelfRepository(context, db, client)
    }

    @After fun tearDown() = db.close()

    @Test fun idlePollReadsTheShelfTwiceWithoutPointQueriesOrWrites() = runBlocking {
        val rows = (1..36).map { i ->
            val book = WebShelfBook("https://books.test/$i", "https://books.test", "Book $i")
            WebShelfRecord(book.id, i.toLong(), book = book)
        }
        latest = WebShelfSnapshot(36, rows)
        repo.connect("https://shelf.test", "a".repeat(32))
        assertNull(repo.status.value.problem)
        assertEquals(36, db.bookDao.all.size)
        queries.clear()
        repo.sync(false)
        assertNull(repo.status.value.problem)
        val statements = queries.map { it.replace("`", "").trim().lowercase().replace(Regex("\\s+"), " ") }
        assertEquals(2, statements.count { it.startsWith("select ") && it.endsWith(" from books") })
        assertFalse(statements.any { it.contains(" from books where ") })
        assertFalse(statements.any { it.startsWith("update books ") || it.startsWith("update or abort books ") })
    }

    @Test fun groupRemovalAndInFlightPrivacyEditsSurviveReconciliation() = runBlocking {
        val groupId = "group-one"
        val group = WebShelfRecord(groupId, 1, group = WebShelfGroup("Shared", 0))
        val book = WebShelfBook("https://books.test/novel", "https://books.test", "Novel", groups = listOf(groupId))
        val row = WebShelfRecord(book.id, 2, book = book)
        latest = WebShelfSnapshot(2, listOf(group, row))
        repo.connect("https://shelf.test", "a".repeat(32))
        assertNull(repo.status.value.problem)
        val nativeGroup = db.bookDao.getBook(book.bookUrl)!!.group
        assertNotEquals(0L, nativeGroup)
        latest = WebShelfSnapshot(3, listOf(group.copy(revision = 3, group = WebShelfGroup("Renamed", 7)), row))
        repo.sync(false)
        assertEquals("Renamed", db.bookGroupDao.getByID(nativeGroup)?.groupName)
        assertEquals(7, db.bookGroupDao.getByID(nativeGroup)?.order)
        val ungrouped = row.copy(revision = 5, book = book.copy(groups = emptyList()))
        latest = WebShelfSnapshot(5, listOf(group.copy(revision = 4, deleted = true, group = null), ungrouped))
        repo.sync(false)
        assertNull(repo.status.value.problem)
        assertEquals(0L, db.bookDao.getBook(book.bookUrl)!!.group)

        onPoll = {
            val current = db.bookDao.getBook(book.bookUrl)!!
            db.bookDao.update(current.copy(isPrivate = true))
            onPoll = {}
        }
        repo.sync(false)
        assertTrue(db.bookDao.getBook(book.bookUrl)!!.isPrivate)
        repo.sync(false)
        assertTrue(posts.last().contains("\"deleted\":true"))
        assertFalse(posts.last().contains(book.name))
    }
}
