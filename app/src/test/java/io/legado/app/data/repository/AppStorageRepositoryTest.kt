package io.legado.app.data.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class AppStorageRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun countsFilesOnceAndKeepsTranslationBytesWithUserData() = runBlocking {
        val root = temporary.newFolder("private").toPath()
        val external = temporary.newFolder("external").toPath()
        val cache = root.resolve("cache")
        val network = cache.resolve("http_cache")
        val chapters = external.resolve("book_cache")
        val database = root.resolve("databases")
        val book = chapters.resolve("novel")
        writeSized(book.resolve("00000-b6fc6a51b7eae461.nb"), 40)
        writeSized(book.resolve("00000-b6fc6a51b7eae461.zh-CN.nb"), 60)
        writeSized(book.resolve("00001-b6fc6a51b7eae461.zh-CN.chunks.jsonl"), 50)
        writeSized(network.resolve("cached-response"), 30)
        writeSized(cache.resolve("in-progress"), 20)
        writeSized(database.resolve("legado.db"), 70)
        writeSized(external.resolve("remote_books/s3/book.txt"), 80)
        val outside = temporary.newFile("outside").toPath().also { Files.write(it, ByteArray(128)) }
        // Some host test runners disallow symlink creation.
        runCatching { Files.createSymbolicLink(root.resolve("outside-link"), outside) }

        val (areas, incomplete) = inspectAppStorage(
            listOf(root, cache, root, external), chapters, listOf(network), listOf(cache), listOf(database),
        )

        assertEquals(40L, areas[AppStorageArea.ReadingCache])
        assertEquals(110L, areas[AppStorageArea.Translations])
        assertEquals(30L, areas[AppStorageArea.NetworkCache])
        assertEquals(20L, areas[AppStorageArea.TemporaryFiles])
        assertEquals(70L, areas[AppStorageArea.DatabaseAndSettings])
        assertEquals(80L, areas[AppStorageArea.LibraryAndFiles])
        assertFalse(incomplete)
    }

    private fun writeSized(file: Path, size: Int) {
        Files.createDirectories(file.parent)
        Files.write(file, ByteArray(size))
    }
}
