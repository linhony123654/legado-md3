package io.legado.app.data.repository

import android.app.Application
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressSyncState
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.CloudStorageSettings
import io.legado.app.domain.model.settings.CloudStorageType
import io.legado.app.domain.model.settings.S3Container
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadingProgressRepositoryTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private lateinit var books: BookRepository
    private val cloud = TestCloud()
    private val book = Book(bookUrl = "https://example.test/novel", name = "Two devices +", author = "Test")
    private val jobs = mutableListOf<kotlinx.coroutines.Job>()

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.injectAsAppCtx()
        fixture = InMemoryAppDatabaseFixture(context)
        val db = fixture.database
        db.bookDao.insert(book)
        db.bookChapterDao.insert(*Array(6) { index ->
            BookChapter(bookUrl = book.bookUrl, url = "chapter$index", index = index, title = "Chapter $index")
        })
        books = BookRepository(db.bookDao, db.bookChapterDao, db)
    }

    @After
    fun tearDown() = runBlocking {
        jobs.forEach { it.cancelAndJoin() }
        cloud.close()
        fixture.close()
    }

    @Test
    fun s3RecoversOfflineWorkAfterProcessRestartAndRetainsFurtherCloudProgress() = runBlocking {
        val settings = settings(CloudStorageType.S3)
        val (a, _) = device("a", settings)
        val (b, bJob) = device("b", settings)
        record(a, 4)
        record(b, 2)
        bJob.cancelAndJoin()
        a.flush()
        val (restarted, _) = device("b", settings)

        assertEquals(2, restarted.observe(book.name, book.author).first().pending?.durChapterIndex)
        restarted.flush()
        assertEquals(4, restarted.getProgress(book.name, book.author)?.durChapterIndex)
        assertNull(restarted.observe(book.name, book.author).first().pending)

        record(restarted, 5)
        restarted.flush()
        assertEquals(5, a.resume(book.bookUrl, progress(4))?.checkpoint?.progress?.durChapterIndex)
    }

    @Test
    fun webDavKeepsTheFlatLegacyFileAndFencesAnOlderDevicesQueue() = runBlocking {
        val settingsA = settings(CloudStorageType.WEBDAV, deviceName = "Phone A")
        val settingsB = settings(CloudStorageType.WEBDAV, deviceName = "Tablet B")
        val (a, _) = device("a", settingsA)
        val (b, _) = device("b", settingsB)
        val legacyPath = "/dav/legado/bookProgress/Two%20devices%20%2B_Test.json"
        cloud.seed(legacyPath, Json.encodeToString(ReadingProgress.serializer(), progress(2)))
        assertEquals(progress(2), a.getProgress(book.name, book.author))
        record(b, 5)

        assertNotNull(a.overwrite(book.bookUrl, progress(1)))
        b.flush()
        val protected = b.observe(book.name, book.author).first()
        assertEquals(progress(5), protected.recoverable)
        assertNull(protected.pending)
        val head = b.resume(book.bookUrl, progress(5))!!
        assertTrue(head.explicitlyReplaced)
        assertEquals(progress(1), head.checkpoint.progress)
        val oldReaderPayload = Json.parseToJsonElement(cloud.body(legacyPath)).jsonObject
        assertEquals("1", oldReaderPayload.getValue("durChapterIndex").toString())
        assertTrue("legadoGeneration" in oldReaderPayload)

        b.acceptResume(progress(5), head.checkpoint)
        record(b, 3)
        b.flush()
        assertEquals(progress(3), a.getProgress(book.name, book.author))
        assertEquals(listOf(3, 1, 2), a.history(book.name, book.author).map { it.progress.durChapterIndex })
    }

    @Test
    fun preservesPendingWorkWhenServerHasNoStrongEtagAndAfterSwitchingDestinations() = runBlocking {
        val settings = settings(CloudStorageType.WEBDAV)
        val (a, _) = device("a", settings)
        val legacyPath = "/dav/legado/bookProgress/Two%20devices%20%2B_Test.json"
        cloud.seed(legacyPath, Json.encodeToString(ReadingProgress.serializer(), progress(1)), weak = true)
        record(a, 3)

        a.flush()

        val pending = a.observe(book.name, book.author).first()
        assertEquals(ReadingProgressSyncState.Issue.VERSION_CHECK, pending.issue)
        assertEquals(progress(3), pending.pending)
        assertEquals(progress(1), a.getProgress(book.name, book.author))
        settings.update { it.copy(webDavDir = "other") }
        a.flush()
        assertNull(a.getProgress(book.name, book.author))

        settings.update { it.copy(webDavDir = "legado") }
        cloud.seed(legacyPath, Json.encodeToString(ReadingProgress.serializer(), progress(1)))
        a.flush()
        assertEquals(progress(3), a.getProgress(book.name, book.author))
        assertNull(a.observe(book.name, book.author).first().pending)
    }

    @Test
    fun coalescesMovesMadeWhileTheSameDeviceIsOverwritingWithoutLosingTheNewGeneration() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.S3))
        record(a, 5)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        cloud.beforeNextWrite = {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        }
        val overwrite = async(Dispatchers.IO) { a.overwrite(book.bookUrl, progress(1)) }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            record(a, 3)
        } finally {
            release.countDown()
        }
        assertNotNull(overwrite.await())

        val state = a.observe(book.name, book.author).first()
        assertEquals(progress(5), state.recoverable)
        assertEquals(progress(3), state.pending)
        a.flush()
        assertEquals(progress(3), a.getProgress(book.name, book.author))
    }

    @Test
    fun aStaleBookRowTitleCannotMakeAReorderedCatalogueLookCompatible() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.WEBDAV))
        cloud.seed(legacyPath, Json.encodeToString(ReadingProgress.serializer(), progress(3)))
        val db = fixture.database
        db.bookDao.update(book.copy(durChapterIndex = 3, durChapterTitle = "Chapter 3"))
        db.bookChapterDao.insert(BookChapter(bookUrl = book.bookUrl, url = "chapter3", index = 3, title = "Other chapter"))

        assertNull(a.resume(book.bookUrl, progress(1)))
        assertEquals(ReadingProgressSyncState.Issue.DIFFERENT_CATALOGUE, a.observe(book.name, book.author).first().issue)
    }

    @Test
    fun firstOpenCanSyncThePositionAlreadySavedBeforeUpgrading() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.S3))

        assertNull(a.resume(book.bookUrl, progress(4)))
        a.flush()
        assertEquals(progress(4), a.getProgress(book.name, book.author))
    }

    @Test
    fun protectsAnImportedWebDavCheckpointWhenTheHistoryWriteFails() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.WEBDAV, deviceName = "Phone A"))
        cloud.seed(legacyPath, Json.encodeToString(ReadingProgress.serializer(), progress(2)))
        cloud.failHistoryWrites = true
        record(a, 4)

        a.flush()

        assertEquals(progress(4), a.observe(book.name, book.author).first().pending)
        assertEquals(progress(2), a.getProgress(book.name, book.author))
        cloud.failHistoryWrites = false
        a.flush()
        assertEquals(listOf(4, 2), a.history(book.name, book.author).map { it.progress.durChapterIndex })
    }

    @Test
    fun firstConditionalCreationRetainsPendingUntilAUsableVersionIsAvailable() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.WEBDAV))
        cloud.omitEtags = true
        record(a, 4)

        a.flush()

        val state = a.observe(book.name, book.author).first()
        assertEquals(ReadingProgressSyncState.Issue.VERSION_CHECK, state.issue)
        assertEquals(progress(4), state.pending)
        cloud.omitEtags = false
        a.flush()
        assertNull(a.observe(book.name, book.author).first().pending)
    }

    @Test
    fun weakEtagCompatibilityModeAllowsSyncWhenWebDavOmitsOrWeakensEtags() = runBlocking {
        val settings = settings(CloudStorageType.WEBDAV)
        settings.update { it.copy(cloud = it.cloud.copy(allowWeakWebDavEtag = true)) }
        val (a, _) = device("a", settings)
        cloud.omitEtags = true
        cloud.allowUnconditionalWrites = true
        record(a, 4)

        a.flush()

        assertNull(a.observe(book.name, book.author).first().pending)
        assertEquals(progress(4), a.getProgress(book.name, book.author))

        cloud.seed(legacyPath, Json.encodeToString(ReadingProgress.serializer(), progress(4)), weak = true)
        record(a, 5)
        a.flush()

        assertNull(a.observe(book.name, book.author).first().pending)
        assertEquals(progress(5), a.getProgress(book.name, book.author))
    }

    @Test
    fun aResumeCandidateBecomesStaleAfterOverwritingOrChangingTargets() = runBlocking {
        val settings = settings(CloudStorageType.S3)
        val (a, _) = device("a", settings)
        record(a, 5)
        a.flush()
        val before = a.resume(book.bookUrl, progress(1))!!
        assertTrue(a.isCurrentResume(before))
        a.overwrite(book.bookUrl, progress(2))
        assertFalse(a.isCurrentResume(before))
        val override = a.resume(book.bookUrl, progress(4))
        assertNull(override)

        val (b, _) = device("b", settings)
        val offer = b.resume(book.bookUrl, progress(3))!!
        assertTrue(b.isCurrentResume(offer))
        settings.update { it.copy(cloud = it.cloud.copy(type = CloudStorageType.WEBDAV)) }
        assertFalse(b.isCurrentResume(offer))
    }

    @Test
    fun sameDeviceSequentialReadingOverwritesWithoutGrowingHistoryOnS3() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.S3))
        record(a, 1)
        a.flush()
        record(a, 2)
        a.flush()
        record(a, 4)
        a.flush()

        assertEquals(listOf(4), a.history(book.name, book.author).map { it.progress.durChapterIndex })
    }

    @Test
    fun sameDeviceSequentialReadingOverwritesAndSkipsHistoryWriteOnWebDav() = runBlocking {
        val (a, _) = device("a", settings(CloudStorageType.WEBDAV, deviceName = "Phone A"))
        record(a, 1)
        a.flush()

        cloud.failHistoryWrites = true
        record(a, 2)
        a.flush()
        record(a, 3)
        a.flush()
        record(a, 5)
        a.flush()

        assertNull(a.observe(book.name, book.author).first().pending)
        assertEquals(listOf(5), a.history(book.name, book.author).map { it.progress.durChapterIndex })

        cloud.failHistoryWrites = false
        assertNotNull(a.overwrite(book.bookUrl, progress(1)))
        assertEquals(listOf(1, 5), a.history(book.name, book.author).map { it.progress.durChapterIndex })

        a.clearHistory(book.name, book.author)
        assertEquals(listOf(1), a.history(book.name, book.author).map { it.progress.durChapterIndex })

        record(a, 2)
        a.flush()
        assertEquals(listOf(2), a.history(book.name, book.author).map { it.progress.durChapterIndex })
    }

    private fun settings(type: CloudStorageType, deviceName: String = "") = TestSettings(
        BackupSettings(
            webDavUrl = "${cloud.endpoint}/dav/",
            webDavAccount = "test",
            webDavPassword = "stub",
            webDavDeviceName = deviceName,
            cloud = CloudStorageSettings(
                type = type,
                containers = listOf(S3Container(
                    id = "bucket", endpoint = cloud.endpoint, bucket = "bucket",
                    capacityMb = 0, accessKey = "test", secretKey = "stub",
                )),
            ),
        ),
    )

    private fun device(label: String, settings: TestSettings): Pair<CloudReadingProgressRepository, kotlinx.coroutines.Job> {
        val job = SupervisorJob().also { jobs += it }
        val queue = ReadingProgressQueue(File(temp.root, "$label.json"), CoroutineScope(job + Dispatchers.IO))
        return CloudReadingProgressRepository(settings, CloudStorageRepository(settings), books, queue) to job
    }

    private fun progress(index: Int) = ReadingProgress(book.name, book.author, index, 25, index * 1000L, "Chapter $index")

    private suspend fun record(device: CloudReadingProgressRepository, index: Int) {
        device.stage(checkNotNull(device.capture(book.bookUrl, progress(index))))
    }

    private val legacyPath = "/dav/legado/bookProgress/Two%20devices%20%2B_Test.json"

    private class TestSettings(value: BackupSettings) : BackupSettingsGateway {
        override val settings = MutableStateFlow(value)
        override val currentSettings get() = settings.value
        override suspend fun update(transform: (BackupSettings) -> BackupSettings) {
            settings.value = transform(settings.value)
        }
    }

    private class TestCloud : AutoCloseable {
        private data class Entry(val body: ByteArray, val etag: String)
        private val documents = mutableMapOf<String, Entry>()
        private var version = 0
        @Volatile var beforeNextWrite: (() -> Unit)? = null
        @Volatile var failHistoryWrites = false
        @Volatile var omitEtags = false
        @Volatile var allowUnconditionalWrites = false
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { handle(it) }
            start()
        }
        val endpoint get() = "http://127.0.0.1:${server.address.port}"

        @Synchronized
        fun seed(path: String, value: String, weak: Boolean = false) {
            val tag = "\"test-${++version}\""
            documents[path] = Entry(value.encodeToByteArray(), if (weak) "W/$tag" else tag)
        }

        @Synchronized
        fun body(path: String) = documents.getValue(path).body.decodeToString()

        @Synchronized
        private fun handle(exchange: HttpExchange) {
            exchange.use {
                val path = it.requestURI.rawPath
                val current = documents[path]
                when (it.requestMethod) {
                    "GET", "HEAD" -> {
                        if (current == null) {
                            it.sendResponseHeaders(404, -1)
                        } else {
                            if (!omitEtags) it.responseHeaders.add("ETag", current.etag)
                            if (it.requestMethod == "HEAD") {
                                it.responseHeaders.add("Content-Length", current.body.size.toString())
                                it.sendResponseHeaders(200, -1)
                            } else {
                                it.sendResponseHeaders(200, current.body.size.toLong())
                                it.responseBody.write(current.body)
                            }
                        }
                    }
                    "PUT" -> {
                        val body = it.requestBody.readBytes()
                        val before = beforeNextWrite
                        beforeNextWrite = null
                        before?.invoke()
                        if (failHistoryWrites && "/bookProgressHistory/" in path) {
                            it.sendResponseHeaders(503, -1)
                            return
                        }
                        val match = it.requestHeaders.getFirst("If-Match")
                        val absent = it.requestHeaders.getFirst("If-None-Match") == "*"
                        val unconditional = allowUnconditionalWrites && match == null && !absent
                        if (unconditional || (current == null && absent) || (current != null && current.etag == match)) {
                            documents[path] = Entry(body, "\"test-${++version}\"")
                            it.sendResponseHeaders(201, -1)
                        } else {
                            it.sendResponseHeaders(412, -1)
                        }
                    }
                    else -> it.sendResponseHeaders(405, -1)
                }
            }
        }

        override fun close() = server.stop(0)
    }
}
