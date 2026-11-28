package io.legado.app.help.storage

import android.app.Application
import android.net.Uri
import io.legado.app.R
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.LocalConfig
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BackupArchiveContentsTest {
    @get:Rule val temp = TemporaryFolder()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        AppConfigStore.init(app)
        stopKoin()
        startKoin { modules(module { single { SettingsRepository() } }) }
        LocalConfig.lastBackup = 4567
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun readmeOnlyZipFailsBeforeChangingPreferencesOrCompletionTime() = runBlocking {
        val archive = ZipUtils.zipByteArray("readme".toByteArray(), "README.txt")
        assertRejected(archive)

        // The offer is remembered even when dismissed or followed by a failed restore.
        assertTrue(LocalConfig.markNewCloudBackupPrompt(120_000))
        assertFalse(LocalConfig.markNewCloudBackupPrompt(120_000))
        assertFalse(LocalConfig.markNewCloudBackupPrompt(180_000))
        assertTrue(LocalConfig.markNewCloudBackupPrompt(180_001))
        assertEquals(4567L, LocalConfig.lastBackup)
    }

    private suspend fun assertRejected(bytes: ByteArray) {
        val before = AppConfigStore.preferences.asMap()
        val archive = temp.newFile().apply { writeBytes(bytes) }
        val error = runCatching { Restore.restore(app, Uri.fromFile(archive)) }.exceptionOrNull()
        assertTrue(error.toString(), error is IOException)
        assertEquals(app.getString(R.string.backup_archive_no_data), error?.message)
        assertEquals(before, AppConfigStore.preferences.asMap())
        assertEquals(4567L, LocalConfig.lastBackup)
    }

    @Test
    fun acceptsSelectiveAndLegacyLayoutsAtTheirActualRestoreLocations() {
        val root = temp.newFolder("recognition")
        val selected = File(root, "bookmark.json")
        selected.writeText("[]")
        assertTrue(BackupArchiveContents.hasNonBubbleData(root))
        selected.delete()
        val preferences = File(root, "config.xml")
        preferences.writeText("<map><boolean name=\"showReadTitle\" value=\"true\"/></map>")
        assertTrue(BackupArchiveContents.hasNonBubbleData(root))
        preferences.writeText("<configuration/>")
        assertFalse(BackupArchiveContents.hasNonBubbleData(root))
        preferences.delete()
        File(root, "docs/bookmark.json").apply { parentFile!!.mkdirs(); writeText("[]") }
        File(root, "httpTtsVoices.json").writeText("[]")
        assertFalse(BackupArchiveContents.hasNonBubbleData(root))
    }

    @Test
    fun brokenModernAndLegacyBubbleOnlyBackupsDoNotReportCompletion() = runBlocking {
        val existing = File(BubblePackageManager.rootDir, "existing/keep.txt").apply {
            parentFile!!.mkdirs()
            writeText("keep")
        }
        for (manifest in listOf("{", """{"ordinary":"json"}""", manifest("notes", version = 9))) {
            val tree = ZipUtils.zipByteArray(manifest.toByteArray(), "bubblePackages/notes/bubble.json")
            assertRejected(tree)
            assertRejected(ZipUtils.zipByteArray(tree, "bubblePackages.zip"))
        }
        val mixedTree = bubbleZip(
            "bubblePackages/notes/bubble.json" to manifest("notes"),
            "bubblePackages/broken/bubble.json" to "{}",
        )
        assertRejected(mixedTree)
        assertTrue(existing.isFile)
        assertFalse(File(BubblePackageManager.rootDir, "notes").exists())
    }

    @Test
    fun legacyBackupInstallsRealPackageAlongsideBrokenPackageAndRecordsCompletion() = runBlocking {
        for (prefix in listOf("", "bubblePackages/")) {
            LocalConfig.lastBackup = 4567
            val name = if (prefix.isEmpty()) "flat" else "wrapped"
            val packages = bubbleZip(
                "${prefix}$name/bubble.json" to manifest(name),
                "${prefix}broken/bubble.json" to "{}",
            )
            val archive = temp.newFile().apply {
                writeBytes(ZipUtils.zipByteArray(packages, "bubblePackages.zip"))
            }
            Restore.restore(app, Uri.fromFile(archive))
            assertTrue(File(BubblePackageManager.rootDir, "$name/bubble.json").isFile)
            assertFalse(File(BubblePackageManager.rootDir, "broken").exists())
            assertTrue(LocalConfig.lastBackup > 4567L)
        }
    }

    private fun manifest(name: String, version: Int = 1): String = GSON.toJson(
        BubblePackageManager.builtinConfig().copy(name = name, dirName = name, formatVersion = version)
    )

    private fun bubbleZip(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((path, content) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
