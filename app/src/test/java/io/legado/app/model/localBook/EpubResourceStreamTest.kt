package io.legado.app.model.localBook

import android.app.Application
import me.ag2s.epublib.domain.LazyResource
import me.ag2s.epublib.epub.ResourcesLoader
import me.ag2s.epublib.util.zip.ZipEntryWrapper
import me.ag2s.epublib.util.zip.ZipFileWrapper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class EpubResourceStreamTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun lazyResourceClosesStreamOnReadFailure() {
        val readFailure = IOException("Fixture read failure")
        var closeCount = 0
        val stream = object : InputStream() {
            override fun read(): Int = throw readFailure
            override fun close() {
                closeCount++
            }
        }
        val resource = LazyResource({ stream }, "chapter.xhtml")

        assertSame(readFailure, assertThrows(IOException::class.java) { resource.data })
        assertEquals(1, closeCount)
    }

    @Test
    fun eagerlyLoadedZipEntryClosesAfterReading() {
        val href = "chapter.xhtml"
        val chapter = "Chapter text".toByteArray()
        val file = temp.newFile("fixture.epub")
        ZipOutputStream(file.outputStream()).use { output ->
            output.putNextEntry(ZipEntry(href))
            output.write(chapter)
            output.closeEntry()
        }
        var closeCount = 0
        ZipFile(file).use { zip ->
            val wrapped = object : ZipFileWrapper(zip) {
                override fun getInputStream(entry: ZipEntryWrapper): InputStream =
                    object : ByteArrayInputStream(chapter) {
                        override fun close() {
                            closeCount++
                        }
                    }
            }

            val resource = ResourcesLoader.loadResources(wrapped, "utf-8").getByHref(href)

            assertArrayEquals(chapter, resource.data)
            assertEquals(1, closeCount)
        }
    }
}
