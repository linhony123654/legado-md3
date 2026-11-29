package io.legado.app.data.repository

import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.ReadingProgressCheckpoint
import io.legado.app.lib.cloud.CloudHttpException
import io.legado.app.lib.cloud.CloudRead
import io.legado.app.lib.cloud.CloudStorageBackend
import io.legado.app.lib.cloud.CloudWriteCondition
import kotlinx.coroutines.runBlocking
import okhttp3.RequestBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.InputStream

class ReadingProgressArchiveTest {
    @Test
    fun importsExistingWebDavPositionAndClearsOnlyHistoryForThatBook() = runBlocking {
        val archive = ReadingProgressArchive(TestStorage())
        val legacy = checkpoint(8)
        val current = checkpoint(16)
        val otherBook = checkpoint(6, name = "Another book")

        assertEquals(listOf(legacy), archive.history(bookName, author, legacy))
        archive.rememberWebDavHead(legacy)
        archive.rememberWebDavHead(current)
        archive.save(otherBook)
        assertEquals(
            listOf(current, legacy),
            archive.history(bookName, author, current),
        )
        archive.clearHistory(bookName, author, clearLatest = true)
        assertEquals(listOf(current), archive.history(bookName, author, current))
        val next = checkpoint(17)
        assertEquals(listOf(next), archive.history(bookName, author, next))
        assertEquals(null, archive.head(bookName, author))
        assertEquals(listOf(otherBook), archive.history("Another book", author))
    }

    @Test
    fun mergesAnotherDevicesWriteAfterAConflict() = runBlocking {
        val backend = TestStorage()
        val archive = ReadingProgressArchive(backend)
        val first = checkpoint(1)
        val otherDevice = checkpoint(3, deviceName = "Tablet")
        val upload = checkpoint(4)
        archive.save(first)
        backend.beforeNextWrite = { ReadingProgressArchive(backend).save(otherDevice) }

        archive.save(upload)

        assertEquals(1, backend.conflicts)
        assertEquals(upload, archive.head(bookName, author))
        assertEquals(listOf(upload, otherDevice, first), archive.history(bookName, author))
    }

    @Test
    fun lateUploadCannotUndoFurtherProgressWrittenByAnotherDevice() = runBlocking {
        val backend = TestStorage()
        val archive = ReadingProgressArchive(backend)
        archive.save(checkpoint(5))
        backend.beforeNextWrite = { ReadingProgressArchive(backend).save(checkpoint(30)) }

        archive.save(checkpoint(20, time = 1_000_000))

        assertEquals(1, backend.conflicts)
        assertEquals(checkpoint(30), archive.head(bookName, author))
    }

    @Test
    fun aNewerClockDoesNotOverrideAFurtherCharacterInTheSameChapter() = runBlocking {
        val archive = ReadingProgressArchive(TestStorage())
        val first = checkpoint(5).let { it.copy(progress = it.progress.copy(durChapterPos = 500)) }
        archive.save(first)

        archive.save(checkpoint(5, time = 1_000_000))

        assertEquals(first, archive.head(bookName, author))
    }

    @Test
    fun aPendingWriteFromBeforeManualOverwriteCannotReplaceIt() = runBlocking {
        val backend = TestStorage()
        val archive = ReadingProgressArchive(backend)
        archive.save(checkpoint(5))
        val manual = checkpoint(2).copy(generation = "explicit")
        backend.beforeNextWrite = { ReadingProgressArchive(backend).save(manual, overwrite = true) }

        val blocked = archive.save(checkpoint(30))

        assertEquals(ProgressMerge.Outcome.GENERATION_CHANGED, blocked.outcome)
        assertEquals(manual, archive.head(bookName, author))
        archive.clearHistory(bookName, author)
        assertEquals(manual, archive.head(bookName, author))
        val next = checkpoint(3).copy(generation = "explicit")
        archive.save(next)
        assertEquals(next, archive.head(bookName, author))
    }

    @Test
    fun clearsAgainstTheNewVersionAndRetainsTheActualLatestPosition() = runBlocking {
        val backend = TestStorage()
        val archive = ReadingProgressArchive(backend)
        val old = checkpoint(5)
        val new = checkpoint(7)
        archive.save(checkpoint(0))
        archive.save(old)
        backend.beforeNextWrite = { ReadingProgressArchive(backend).save(new) }

        archive.clearHistory(bookName, author)

        assertEquals(1, backend.conflicts)
        assertEquals(new, archive.head(bookName, author))
        assertEquals(listOf(new), archive.history(bookName, author))
    }

    @Test
    fun coalescesSuccessiveIdenticalPositionsAndBoundsTheHistory() = runBlocking {
        val archive = ReadingProgressArchive(TestStorage())
        for (chapter in 0..35) {
            archive.save(checkpoint(chapter, deviceName = "Reader-${chapter % 2}"))
        }
        val latest = checkpoint(35, time = 100_000, deviceName = "Reader-1")
        archive.save(latest)

        val entries = archive.history(bookName, author)
        assertEquals(30, entries.size)
        assertEquals(checkpoint(35, deviceName = "Reader-1"), entries.first())
        assertEquals(34, entries[1].progress.durChapterIndex)
        assertEquals(6, entries.last().progress.durChapterIndex)
    }

    @Test
    fun sameDeviceSequentialForwardReadingOverwritesWithoutGrowingHistory() = runBlocking {
        val archive = ReadingProgressArchive(TestStorage())
        archive.save(checkpoint(5, pos = 100, time = 1_000L))
        archive.save(checkpoint(5, pos = 500, time = 2_000L))
        archive.save(checkpoint(6, time = 3_000L))
        archive.save(checkpoint(7, time = 4_000L))
        archive.save(checkpoint(9, time = 5_000L))
        val latest = checkpoint(12, time = 6_000L)
        archive.save(latest)

        assertEquals(listOf(latest), archive.history(bookName, author))

        val unnamedArchive = ReadingProgressArchive(TestStorage())
        unnamedArchive.save(checkpoint(1, time = 1_000L, deviceName = null))
        val unnamedLatest = checkpoint(4, time = 2_000L, deviceName = "   ")
        unnamedArchive.save(unnamedLatest)

        assertEquals(listOf(unnamedLatest), unnamedArchive.history(bookName, author))
    }

    @Test
    fun retainsHistoryOnDeviceChangeLargeChapterJumpAndManualOverwrite() = runBlocking {
        val archive = ReadingProgressArchive(TestStorage())
        val start = checkpoint(5, time = 1_000L, deviceName = "Phone")
        val jumped = checkpoint(10, time = 2_000L, deviceName = "Phone")
        val sequentialAfterJump = checkpoint(12, time = 3_000L, deviceName = "Phone")
        val switchedDevice = checkpoint(13, time = 4_000L, deviceName = "Tablet")
        val manualOverwrite = checkpoint(8, time = 5_000L, deviceName = "Tablet").copy(generation = "g1")

        archive.save(start)
        archive.save(jumped)
        assertEquals(listOf(jumped, start), archive.history(bookName, author))

        archive.save(sequentialAfterJump)
        assertEquals(listOf(sequentialAfterJump, start), archive.history(bookName, author))

        archive.save(switchedDevice)
        assertEquals(listOf(switchedDevice, sequentialAfterJump, start), archive.history(bookName, author))

        archive.save(manualOverwrite, overwrite = true)
        assertEquals(
            listOf(manualOverwrite, switchedDevice, sequentialAfterJump, start),
            archive.history(bookName, author),
        )
    }

    private fun checkpoint(
        index: Int,
        time: Long = index * 1_000L,
        name: String = bookName,
        pos: Int = 12,
        deviceName: String? = "Reader",
    ) = ReadingProgressCheckpoint(
        progress = ReadingProgress(name, author, index, pos, time, "Chapter $index"),
        syncedAt = time,
        deviceName = deviceName,
    )

    private class TestStorage : CloudStorageBackend {
        private data class Stored(val bytes: ByteArray, val etag: String)

        private val objects = mutableMapOf<String, Stored>()
        private var version = 0
        var conflicts = 0
            private set
        var beforeNextWrite: (suspend () -> Unit)? = null

        override suspend fun <T> read(path: String, decode: suspend (InputStream) -> T): CloudRead<T>? =
            objects[path]?.let { stored ->
                CloudRead(stored.bytes.inputStream().use { decode(it) }, stored.etag)
            }

        override suspend fun put(path: String, body: RequestBody, condition: CloudWriteCondition?) {
            val competingWrite = beforeNextWrite
            beforeNextWrite = null
            competingWrite?.invoke()
            val current = objects[path]
            val matches = when (condition) {
                CloudWriteCondition.Absent -> current == null
                is CloudWriteCondition.Matches -> current?.etag == condition.etag
                null -> false
            }
            if (!matches) {
                conflicts++
                throw CloudHttpException(412, "PUT", "Test storage")
            }
            val buffer = Buffer()
            body.writeTo(buffer)
            objects[path] = Stored(buffer.readByteArray(), "\"${++version}\"")
        }

        override suspend fun delete(path: String) {
            objects.remove(path)
        }
    }

    private companion object {
        const val bookName = "A reader's book"
        const val author = "An author"
    }
}
