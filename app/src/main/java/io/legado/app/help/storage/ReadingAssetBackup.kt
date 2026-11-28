package io.legado.app.help.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.JsonParser
import io.legado.app.data.entities.HighlightRule
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.lib.cloud.copyBoundedTo
import io.legado.app.utils.FileUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/** The backup keeps its historical JSON files and adds portable bg/, font/, and fonts/ entries. */
internal class ReadingAssetBackup(private val context: Context, private val root: File) {
    private val staged = mutableMapOf<Pair<ReadingAssetDirectory, String>, String>()

    suspend fun stageLibrary(includeReading: Boolean, includeTheme: Boolean) {
        readingAssetFileLock.withLock {
            val sources = checkedFiles(includeReading, includeTheme) { it.localFolder(context) }
            for ((directory, files) in sources) {
                for (source in files) {
                    currentCoroutineContext().ensureActive()
                    val archivePath = "${directory.folder}/${source.name}"
                    val target = File(root, archivePath)
                    target.parentFile?.mkdirs()
                    source.inputStream().use { input ->
                        target.outputStream().use { input.copyBoundedTo(it, MaxReadingAssetBytes) }
                    }
                    staged[directory to source.absolutePath] = archivePath
                }
            }
        }
    }

    fun archiveFolders(): List<File> = ReadingAssetDirectory.entries
        .map { File(root, it.folder) }
        .filter { it.isDirectory }

    suspend fun stageReference(directory: ReadingAssetDirectory, value: String): String {
        if (value.isBlank()) return value
        return staged.getOrPut(directory to value) {
            val uri = Uri.parse(value)
            if (uri.scheme == "content") {
                // A document-folder grant stays on the old device. Include the selected font
                // when the grant is still readable, and retain the old reference otherwise.
                val name = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull()?.takeIf(directory.kind::acceptsAssetName) ?: return@getOrPut value
                val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                    ?: return@getOrPut value
                input.use {
                    val file = installReadingAsset(it, File(root, directory.folder), directory.kind, name, validate = false)
                    "${directory.folder}/${file.name}"
                }
            } else {
                val path = if (uri.scheme == "file") uri.path.orEmpty() else value
                val file = if (directory == ReadingAssetDirectory.Backgrounds) {
                    ReadStyleResolver.backgroundPath(2, path)?.let(::File)
                } else FileUtils.resolveAssetFile(path)
                if (file == null || !file.isFile || !directory.kind.acceptsAssetName(file.name)) {
                    return@getOrPut value
                }
                staged[directory to file.absolutePath] ?: file.inputStream().use {
                    val asset = installReadingAsset(it, File(root, directory.folder), directory.kind, file.name, validate = false)
                    "${directory.folder}/${asset.name}"
                }
            }
        }
    }

    suspend fun restoreLibrary(
        includeReading: Boolean,
        includeTheme: Boolean,
        highlightRules: List<HighlightRule> = emptyList(),
    ): ReadingAssetRestorePaths {
        val ruleFonts = if (includeReading) emptySet() else highlightRules.mapNotNull { rule ->
            rule.fontPath?.let { ReadingAssetDirectory.ReaderFonts.referenceName(it) }
        }.toSet()
        val sources = checkedFiles(includeReading, includeTheme, ruleFonts) { File(root, it.folder) }
        val restored = sources.mapValues { (directory, files) ->
            val target = directory.localFolder(context)
            files.associate { source ->
                val local = source.inputStream().buffered().use {
                    installReadingAsset(it, target, directory.kind, source.name, validate = false)
                }
                source.name to local.absolutePath
            }
        }
        return ReadingAssetRestorePaths(restored)
    }

    private fun checkedFiles(
        reading: Boolean,
        theme: Boolean,
        ruleFonts: Set<String> = emptySet(),
        folder: (ReadingAssetDirectory) -> File,
    ): Map<ReadingAssetDirectory, List<File>> = buildList {
        if (reading) add(ReadingAssetDirectory.Backgrounds)
        if (reading || ruleFonts.isNotEmpty()) add(ReadingAssetDirectory.ReaderFonts)
        if (theme) add(ReadingAssetDirectory.AppFonts)
    }.associateWith { directory ->
        val files = directory.list(folder(directory))
        val selected = if (!reading && directory == ReadingAssetDirectory.ReaderFonts) {
            files.filter { it.name in ruleFonts }
        } else files
        selected.onEach { file ->
            if (file.length() > MaxReadingAssetBytes) {
                throw IOException("素材 ${file.name} 超过 ${MaxReadingAssetBytes / 1024 / 1024} MiB")
            }
        }
    }
}

internal class ReadingAssetRestorePaths(
    private val restored: Map<ReadingAssetDirectory, Map<String, String>>,
) {
    fun rebind(directory: ReadingAssetDirectory, value: String): String {
        val name = directory.referenceName(value) ?: return value
        return restored[directory]?.get(name) ?: value
    }
}

private fun ReadingAssetDirectory.referenceName(value: String): String? {
    if (value.isBlank() || value.startsWith("content:")) return null
    val uri = Uri.parse(value)
    val file = File(if (uri.scheme == "file") uri.path ?: return null else value)
    return file.name.takeIf {
        file.parentFile == null || file.parentFile?.name == folder || (!file.isAbsolute && file.parent == "files")
    }
}

internal suspend fun List<HighlightRule>.mapHighlightFonts(
    transform: suspend (ReadingAssetDirectory, String) -> String,
): List<HighlightRule> = map { rule ->
    val font = rule.fontPath
    if (font.isNullOrBlank()) rule else rule.copy(fontPath = transform(ReadingAssetDirectory.ReaderFonts, font))
}

internal suspend fun mapReadingConfigAssets(
    json: String,
    transform: suspend (ReadingAssetDirectory, String) -> String,
): String {
    val root = JsonParser.parseString(json)
    val entries = if (root.isJsonArray) root.asJsonArray.toList() else listOf(root)
    for (entry in entries) {
        if (!entry.isJsonObject) continue
        val config = entry.asJsonObject
        for ((type, path) in readingBackgroundKeys) {
            if (config[type]?.takeIf { it.isJsonPrimitive }?.asString != "2") continue
            val value = config[path]?.takeIf { it.isJsonPrimitive }?.asString ?: continue
            config.addProperty(path, transform(ReadingAssetDirectory.Backgrounds, value))
        }
        for (path in readingFontKeys) {
            val value = config[path]?.takeIf { it.isJsonPrimitive }?.asString ?: continue
            config.addProperty(path, transform(ReadingAssetDirectory.ReaderFonts, value))
        }
        config.get("highlightRules")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { entry ->
            if (entry.isJsonObject) {
                val rule = entry.asJsonObject
                val font = rule.get("fontPath")
                if (font?.isJsonPrimitive == true && font.asJsonPrimitive.isString) {
                    rule.addProperty("fontPath", transform(ReadingAssetDirectory.ReaderFonts, font.asString))
                }
            }
        }
    }
    return root.toString()
}

private val readingBackgroundKeys = mapOf(
    "bgType" to "bgStr",
    "bgTypeNight" to "bgStrNight",
    "bgTypeEInk" to "bgStrEInk",
)

private val readingFontKeys = listOf("textFont", "titleFont", "headerFont", "footerFont")
