package io.legado.app.data.repository

import io.legado.app.domain.model.CloudCachedBook
import io.legado.app.utils.compress.CloudZipExtractor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ChapterCacheArchiveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun readsArchiveManifestAndChapterFromFlatAndNestedLayouts() = runBlocking {
        val expected = CloudCachedBook(bookUrl = "https://source.test/book", origin = "https://source.test")
        val entry = CloudManifestChapter(index = 1, url = "chapter1", title = "第一章", cached = true)
        val manifest = ChapterCacheManifest(
            bookUrl = expected.bookUrl, origin = expected.origin, name = "Book", chapters = listOf(entry),
        )
        val fileName = entry.chapter(expected.bookUrl).getFileName()
        for (nested in listOf(false, true)) {
            val file = if (nested) "${fileName.substringBeforeLast('.')}/$fileName" else fileName
            val zip = archive(
                mapOf(
                    "book/cache_manifest.json" to chapterCacheJson.encodeToString(manifest),
                    "book/$file" to "chapter",
                ),
            )
            val unpacked = ChapterCacheArchive.unpack(zip, temporary.newFolder(), expected)
            assertEquals("chapter", unpacked.content(entry)?.readText())
        }
    }

    @Test
    fun readsArchiveUrlHashedChapterBeforeLegacyTitleHashedChapter() = runBlocking {
        val expected = CloudCachedBook(bookUrl = "https://source.test/book", origin = "https://source.test")
        val relative = CloudManifestChapter(
            index = 12, title = "Chapter Twelve", baseUrl = "https://source.test/book/toc",
            url = "chapter-12 , {\"method\":\"POST\"}", cached = true,
        )
        val absolute = CloudManifestChapter(
            index = 13, title = "Chapter Thirteen", url = "https://source.test/book/chapter-13", cached = true,
        )
        val manifest = ChapterCacheManifest(
            bookUrl = expected.bookUrl, origin = expected.origin, name = "Book", chapters = listOf(relative, absolute),
        )
        val zip = archive(
            mapOf(
                "book/cache_manifest.json" to chapterCacheJson.encodeToString(manifest),
                "book/${relative.chapter(expected.bookUrl).getFileName()}" to "old content",
                // Archive hashes url| plus the absolute chapter URL, including its request options.
                "book/c-bd9018f9039b7d44.nb" to "current content",
                "book/c-54b21f9f78a56b57.nb" to "URL-hashed chapter",
            ),
        )
        val unpacked = ChapterCacheArchive.unpack(zip, temporary.newFolder(), expected)
        assertEquals("URL-hashed chapter", unpacked.content(absolute)?.readText())
        assertEquals("current content", unpacked.content(relative)?.readText())
    }

    @Test
    fun rejectsTraversalAndMismatchedBookBeforeRestoring() = runBlocking {
        val zip = archive(mapOf("../escaped" to "unexpected"))
        val destination = temporary.newFolder("staged")
        val traversal = runCatching { CloudZipExtractor.extract(zip, destination) }.exceptionOrNull()
        assertTrue(traversal is IOException)
        assertFalse(File(temporary.root, "escaped").exists())

        val manifest = ChapterCacheManifest(
            bookUrl = "https://source.test/book", origin = "https://source.test", name = "Book",
            chapters = listOf(CloudManifestChapter(url = "chapter1", title = "One", cached = true)),
        )
        val wrongSource = CloudCachedBook(bookUrl = manifest.bookUrl, origin = "https://other.test")
        val bundle = archive(mapOf("cache_manifest.json" to chapterCacheJson.encodeToString(manifest)))
        assertTrue(runCatching { ChapterCacheArchive.unpack(bundle, temporary.newFolder(), wrongSource) }.isFailure)
    }

    @Test
    fun addingDownloadedContentDoesNotReplaceLocalContent() = runBlocking {
        val local = temporary.newFile().apply { writeText("local") }
        val remote = temporary.newFile().apply { writeText("remote") }
        assertFalse(copyCacheFileIfMissing(remote, local))
        assertEquals("local", local.readText())
        val absent = File(temporary.newFolder(), "chapter.nb")
        assertTrue(copyCacheFileIfMissing(remote, absent))
        assertEquals("remote", absent.readText())
    }

    private fun archive(contents: Map<String, String>): File = temporary.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, data) in contents) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
        }
    }
}
