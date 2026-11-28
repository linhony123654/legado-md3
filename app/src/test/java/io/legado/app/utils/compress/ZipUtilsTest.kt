package io.legado.app.utils.compress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipUtilsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun preservesEmptyDirectoriesAndNestedFiles() {
        val zip = folder.newFile("assets.zip")
        ZipOutputStream(zip.outputStream()).use { archive ->
            archive.putNextEntry(ZipEntry("empty/"))
            archive.closeEntry()
            archive.putNextEntry(ZipEntry("styles/one.json"))
            archive.write("{}".toByteArray())
            archive.closeEntry()
        }
        val destination = folder.newFolder("unpacked")
        val files = ZipUtils.unZipToPath(zip, destination)
        assertEquals(listOf(File(destination, "styles/one.json").canonicalFile), files)
        assertEquals("{}", files.single().readText())
        assertTrue(File(destination, "empty").isDirectory)
    }

    @Test
    fun extractionTargetMustBeWithinDestinationPathSegments() {
        val destination = folder.newFolder("backup").canonicalFile.toPath()
        val child = destination.resolve("bg/cover.png").toFile()
        assertEquals(child, ZipUtils.checkedExtractionTarget(destination, child))
        val sibling = File(folder.newFolder("backup-old"), "cover.png")
        assertThrows(SecurityException::class.java) {
            ZipUtils.checkedExtractionTarget(destination, sibling)
        }
    }
}
