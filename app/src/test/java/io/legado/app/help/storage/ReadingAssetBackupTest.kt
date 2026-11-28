package io.legado.app.help.storage

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.JsonParser
import io.legado.app.data.entities.HighlightRule
import io.legado.app.domain.model.ReadingAssetKind
import io.legado.app.utils.compress.ZipUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadingAssetBackupTest {
    @get:Rule val folders = TemporaryFolder()

    @Test
    fun `archive restores unused assets and resolves styles on another device without replacing local files`() = runBlocking {
        val old = storage("old")
        val device = storage("new")
        val background = asset(old, ReadingAssetDirectory.Backgrounds, "纸纹.png", "archived image")
        asset(old, ReadingAssetDirectory.Backgrounds, "Unused.jpg", "unused")
        val font = asset(old, ReadingAssetDirectory.ReaderFonts, "Novel.otf", "reading font")
        val appFont = asset(old, ReadingAssetDirectory.AppFonts, "Interface.ttf", "app font")
        val local = asset(device, ReadingAssetDirectory.Backgrounds, background.name, "existing image")
        val original = """
            [{"bgType":2,"bgStr":"${background.path}","bgTypeNight":0,"bgStrNight":"#000000",
              "bgTypeEInk":null,"textFont":"${font.toURI()}","someNewField":true}]
        """.trimIndent()

        val bundle = ReadingAssetBackup(old, folders.newFolder("staging"))
        bundle.stageLibrary(includeReading = true, includeTheme = true)
        val exported = mapReadingConfigAssets(original, bundle::stageReference)
        val exportedFont = bundle.stageReference(ReadingAssetDirectory.AppFonts, appFont.path)
        assertTrue(exported.contains("bg/${background.name}"))
        assertTrue(exported.contains("font/${font.name}"))
        val zip = File(folders.root, "backup.zip")
        assertTrue(ZipUtils.zipFiles(bundle.archiveFolders(), zip))
        val extracted = folders.newFolder("restoring")
        ZipUtils.unZipToPath(zip, extracted)

        val restore = ReadingAssetBackup(device, extracted)
        val paths = restore.restoreLibrary(includeReading = true, includeTheme = true)
        val config = JsonParser.parseString(mapReadingConfigAssets(exported, paths::rebind))
            .asJsonArray[0].asJsonObject
        val restoredImage = File(config["bgStr"].asString)
        assertNotEquals(local.path, restoredImage.path)
        assertEquals("archived image", restoredImage.readText())
        assertEquals("existing image", local.readText())
        assertEquals("unused", File(restoredImage.parent, "Unused.jpg").readText())
        assertEquals("reading font", File(config["textFont"].asString).readText())
        assertEquals("#000000", config["bgStrNight"].asString)
        assertTrue(config["someNewField"].asBoolean)
        assertEquals("app font", File(paths.rebind(ReadingAssetDirectory.AppFonts, exportedFont)).readText())

        val again = restore.restoreLibrary(includeReading = true, includeTheme = true)
        assertEquals(restoredImage.path, again.rebind(ReadingAssetDirectory.Backgrounds, background.name))
        assertEquals(3, ReadingAssetDirectory.Backgrounds.list(local.parentFile!!).size)
    }

    @Test
    fun `highlight fonts from a document URI survive rule-only restore and filename collision`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val selected = File(app.cacheDir, "display-font.otf").apply { writeText("selected font") }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileProvider", selected).toString()
        val rules = listOf(HighlightRule(id = "rule", fontPath = uri), HighlightRule(id = "plain"))
        val config = """{"highlightRules":[{"fontPath":"$uri","unknown":42}]}"""
        val stage = folders.newFolder("rule-backup")
        val export = ReadingAssetBackup(app, stage)
        export.stageLibrary(includeReading = false, includeTheme = false)
        val ruleFile = File(stage, "highlightRule.json").apply {
            writeText(Gson().toJson(rules.mapHighlightFonts(export::stageReference)))
        }
        val configFile = File(stage, "readConfig.json").apply {
            writeText(mapReadingConfigAssets(config, export::stageReference))
        }
        assertTrue(ruleFile.readText().contains("font/display-font.otf"))
        File(stage, "font/unused.ttf").writeText("unselected font")

        val zip = File(folders.root, "highlight.zip")
        assertTrue(ZipUtils.zipFiles(export.archiveFolders() + listOf(ruleFile, configFile), zip))
        val extracted = folders.newFolder("rule-restore")
        ZipUtils.unZipToPath(zip, extracted)
        val device = storage("new-device")
        val existing = asset(device, ReadingAssetDirectory.ReaderFonts, selected.name, "existing font")
        val savedRules = Gson().fromJson(File(extracted, ruleFile.name).readText(), Array<HighlightRule>::class.java).toList()
        val paths = ReadingAssetBackup(device, extracted).restoreLibrary(false, false, savedRules)
        val restored = savedRules.mapHighlightFonts(paths::rebind)
        val actualFont = File(requireNotNull(restored.first().fontPath))
        assertNotEquals(existing, actualFont)
        assertEquals("selected font", actualFont.readText())
        assertEquals("existing font", existing.readText())
        assertEquals(null, restored.last().fontPath)
        assertFalse(File(existing.parentFile, "unused.ttf").exists())
        val nested = JsonParser.parseString(mapReadingConfigAssets(
            File(extracted, configFile.name).readText(), paths::rebind,
        )).asJsonObject.getAsJsonArray("highlightRules")[0].asJsonObject
        assertEquals(actualFont.path, nested["fontPath"].asString)
        assertEquals(42, nested["unknown"].asInt)
    }

    @Test
    fun `legacy references rebind only to available assets in their own directory`() = runBlocking {
        val paths = ReadingAssetRestorePaths(
            mapOf(ReadingAssetDirectory.ReaderFonts to mapOf("青字.ttf" to "/current/font/青字.ttf"))
        )
        assertEquals(
            "/current/font/青字.ttf",
            paths.rebind(ReadingAssetDirectory.ReaderFonts, "file:///legacy/files/font/%E9%9D%92%E5%AD%97.ttf"),
        )
        val missing = "/legacy/files/bg/missing.png"
        assertEquals(missing, paths.rebind(ReadingAssetDirectory.Backgrounds, missing))
        assertEquals(
            "/Downloads/青字.ttf",
            paths.rebind(ReadingAssetDirectory.ReaderFonts, "/Downloads/青字.ttf"),
        )
    }

    @Test
    fun `interrupted import leaves no visible asset and preserves an existing file`() = runBlocking {
        val directory = folders.newFolder("gallery")
        val existing = File(directory, "Cover.png").apply { writeText("existing") }
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("connection interrupted")
        }
        val result = runCatching {
            installReadingAsset(broken, directory, ReadingAssetKind.Image, "Cover.png", validate = false)
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals("existing", existing.readText())
        assertEquals(listOf(existing), directory.listFiles()?.toList())
        assertFalse(ReadingAssetKind.Image.acceptsAssetName("../Cover.png"))
    }

    @Test
    fun `oversized legacy asset fails backup and restore before publishing any selected files`() = runBlocking {
        val device = storage("device")
        val gallery = ReadingAssetDirectory.Backgrounds
        asset(device, gallery, "local.png", "existing")
        val localFont = asset(device, ReadingAssetDirectory.ReaderFonts, "large.otf", "")
        RandomAccessFile(localFont, "rw").use { it.setLength(MaxReadingAssetBytes + 1) }

        val staging = folders.newFolder("staging")
        val backup = ReadingAssetBackup(device, staging)
        assertTrue(runCatching { backup.stageLibrary(true, false) }.exceptionOrNull() is IOException)
        assertTrue(backup.archiveFolders().isEmpty())

        File(staging, "bg").mkdirs()
        File(staging, "bg/new.png").writeText("new")
        File(staging, "font").mkdirs()
        RandomAccessFile(File(staging, "font/large.otf"), "rw").use { it.setLength(MaxReadingAssetBytes + 1) }
        assertTrue(runCatching { backup.restoreLibrary(true, false) }.exceptionOrNull() is IOException)
        assertEquals(listOf("local.png"), gallery.list(gallery.localFolder(device)).map { it.name })
        backup.restoreLibrary(includeReading = false, includeTheme = true)
        Unit
    }

    @Test
    fun `empty local restore propagates failure and cleans its staging directory`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        fun stagingDirectories() = app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("restore-") }.toSet()
        val before = stagingDirectories()
        val source = Uri.fromFile(folders.newFile("empty.zip"))
        val error = runCatching { Restore.restore(app, source) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(before, stagingDirectories())
    }

    private fun storage(name: String): Context {
        val root = folders.newFolder(name)
        return object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = File(root, "internal").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = File(root, "external").apply { mkdirs() }
        }
    }

    private fun asset(context: Context, area: ReadingAssetDirectory, name: String, data: String): File =
        File(area.localFolder(context), name).apply {
            parentFile?.mkdirs()
            writeText(data)
        }
}
