package io.legado.app.help.storage

import android.util.Xml
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.model.BookCover
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException

internal object BackupArchiveContents {
    // These root entries are written by Backup. httpTtsVoices supplements httpTTS and
    // cannot be restored on its own. Older backups can contain only one section.
    val files = setOf(
        "bookshelf.json",
        "bookmark.json",
        "bookMarking.json",
        "bookGroup.json",
        "bookSource.json",
        "rssSources.json",
        "rssStar.json",
        "replaceRule.json",
        "readRecord.json",
        "readRecordDetail.json",
        "readRecordSession.json",
        "searchHistory.json",
        "sourceSub.json",
        "txtTocRule.json",
        "httpTTS.json",
        "httpTtsVoices.json",
        "keyboardAssists.json",
        "dictRule.json",
        "homepageModules.json",
        "homepageCustomSets.json",
        "highlightRule.json",
        "highlightTagRule.json",
        "tagGroupRule.json",
        "servers.json",
        DirectLinkUpload.ruleFileName,
        ReadBookConfig.configFileName,
        ReadBookConfig.shareConfigFileName,
        ThemeConfigStore.configFileName,
        BookCover.configFileName,
        "config.xml"
    )

    fun hasNonBubbleData(root: File): Boolean {
        val preferences = File(root, "config.xml")
        if (preferences.isFile && isPreferencesMap(preferences)) return true
        if (files.any { name ->
                name != "config.xml" && name != "httpTtsVoices.json" && isDataFile(File(root, name))
            }) return true

        return ReadingAssetDirectory.entries.any { dir ->
            dir.list(File(root, dir.folder)).any { it.length() > 0L }
        }
    }

    private fun isDataFile(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        // servers.json can be the legacy AES ciphertext written by Backup.
        return when (file.name) {
            "servers.json" -> isJsonFile(file, allowObject = false) || isEncodedServerBackup(file)
            DirectLinkUpload.ruleFileName, BookCover.configFileName ->
                isJsonFile(file, allowObject = true, allowArray = false)
            ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName ->
                isJsonFile(file, allowObject = true)
            else -> isJsonFile(file, allowObject = false)
        }
    }

    private fun isEncodedServerBackup(file: File): Boolean {
        // Both hexadecimal and Base64 AES ciphertext are accepted by BackupAES.
        var symbols = 0L
        var padding = 0
        var allHex = true
        file.inputStream().buffered().use { input ->
            while (true) {
                val byte = input.read()
                if (byte < 0) break
                val char = byte.toChar()
                when {
                    char.isWhitespace() -> continue
                    char == '=' && padding < 2 -> padding++
                    padding == 0 && (char in '0'..'9' || char in 'a'..'z' || char in 'A'..'Z' || char == '+' || char == '/') -> {
                        allHex = allHex && (char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F')
                        symbols++
                    }
                    else -> return false
                }
            }
        }
        if (symbols == 0L) return false
        if (allHex && padding == 0 && symbols % 32 == 0L) return true
        val bytes = symbols * 6 / 8
        return bytes > 0 && bytes % 16 == 0L && symbols % 4 != 1L &&
            (padding == 0 || (symbols + padding) % 4 == 0L)
    }

    private fun isJsonFile(file: File, allowObject: Boolean, allowArray: Boolean = true): Boolean {
        if (!file.isFile) return false
        return try {
            JsonReader(file.bufferedReader()).use { reader ->
                val token = reader.peek()
                if (!(allowArray && token == JsonToken.BEGIN_ARRAY || allowObject && token == JsonToken.BEGIN_OBJECT)) {
                    return@use false
                }
                reader.skipValue()
                reader.peek() == JsonToken.END_DOCUMENT
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun isPreferencesMap(file: File): Boolean = try {
        file.inputStream().buffered().use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, null)
            if (parser.nextTag() != XmlPullParser.START_TAG || parser.name != "map") return@use false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                // Require the whole preferences map to be well-formed.
            }
            true
        }
    } catch (_: XmlPullParserException) {
        false
    } catch (_: IOException) {
        false
    }
}
