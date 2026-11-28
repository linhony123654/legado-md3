package io.legado.app.data.repository

import androidx.annotation.Keep
import io.legado.app.domain.model.skin.BuiltInReadingSkins
import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinArtPlacement
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinPalette
import io.legado.app.domain.model.skin.ReadingSkinParticleDensity
import io.legado.app.domain.model.skin.ReadingSkinParticlePreset
import io.legado.app.domain.model.skin.ReadingSkinTriggerMode
import io.legado.app.domain.model.skin.ReadingSkinVectorMotif
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Self-contained `.legadoskin.zip` archive encoder/decoder with strict security guards:
 * Zip-Slip prevention, entry count & uncompressed byte limits, manifest validation,
 * and magic-byte verification for images, animated GIF/WebP, MP4/WebM video, and TTF/OTF fonts.
 */
object ReadingSkinPackTransfer {
    const val MANIFEST_ENTRY = "skin_manifest.json"
    const val SCHEMA_VERSION = 1
    const val MAX_ENTRY_COUNT = 32
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 40L * 1024L * 1024L
    const val MAX_SINGLE_MEDIA_BYTES = 24L * 1024L * 1024L

    @Keep
    data class SkinManifest(
        val schemaVersion: Int = SCHEMA_VERSION,
        val name: String = "",
        val mediaKind: String = ReadingSkinMediaKind.BuiltInVector.storedValue,
        val vectorMotif: String = ReadingSkinVectorMotif.JadeBamboo.storedValue,
        val dayMediaAsset: String = "",
        val nightMediaAsset: String = "",
        val artPlacement: String = ReadingSkinArtPlacement.TopRight.storedValue,
        val artOpacity: Float = 0.36f,
        val particlePreset: String = ReadingSkinParticlePreset.BambooLeaves.storedValue,
        val particleDensity: String = ReadingSkinParticleDensity.Low.storedValue,
        val triggerMode: String = ReadingSkinTriggerMode.ChapterStartOnly.storedValue,
        val chapterFlourishSeconds: Int = 6,
        val dayPalette: ReadingSkinPalette = BuiltInReadingSkins.jadeBamboo.dayPalette,
        val nightPalette: ReadingSkinPalette = BuiltInReadingSkins.jadeBamboo.nightPalette,
        val applyPaperPalette: Boolean = true,
        val linkMenuPalette: Boolean = true,
        val fontAsset: String = "",
    )

    data class DetectedMedia(
        val kind: ReadingSkinMediaKind,
        val extension: String,
    )

    data class ImportedSkinPack(
        val skin: ReadingSkin,
        val dayMediaBytes: ByteArray? = null,
        val dayMediaFileName: String = "",
        val nightMediaBytes: ByteArray? = null,
        val nightMediaFileName: String = "",
        val fontBytes: ByteArray? = null,
        val fontFileName: String = "",
    )

    fun safeExportFileName(skinName: String): String {
        val cleaned = skinName
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim('.')
            .ifBlank { "reading-skin" }
        return "$cleaned.legadoskin.zip"
    }

    fun exportToBytes(
        skin: ReadingSkin,
        dayMediaFile: File? = null,
        nightMediaFile: File? = null,
        fontFile: File? = null,
    ): ByteArray {
        val dayAssetPath = dayMediaFile?.takeIf { it.isFile && it.length() > 0 }?.let {
            "assets/${sanitizeFileName(it.name, "day.bin")}"
        }.orEmpty()
        val nightAssetPath = nightMediaFile
            ?.takeIf { it.isFile && it.length() > 0 && it.canonicalPath != dayMediaFile?.canonicalPath }
            ?.let { "assets/${sanitizeFileName(it.name, "night.bin")}" }
            .orEmpty()
        val fontAssetPath = fontFile?.takeIf { it.isFile && it.length() > 0 }?.let {
            "fonts/${sanitizeFileName(it.name, "font.ttf")}"
        }.orEmpty()

        val manifest = SkinManifest(
            schemaVersion = SCHEMA_VERSION,
            name = skin.name,
            mediaKind = skin.mediaKind.storedValue,
            vectorMotif = skin.vectorMotif.storedValue,
            dayMediaAsset = dayAssetPath,
            nightMediaAsset = nightAssetPath,
            artPlacement = skin.artPlacement.storedValue,
            artOpacity = skin.safeArtOpacity,
            particlePreset = skin.particlePreset.storedValue,
            particleDensity = skin.particleDensity.storedValue,
            triggerMode = skin.triggerMode.storedValue,
            chapterFlourishSeconds = skin.safeFlourishSeconds,
            dayPalette = skin.dayPalette,
            nightPalette = skin.nightPalette,
            applyPaperPalette = skin.applyPaperPalette,
            linkMenuPalette = skin.linkMenuPalette,
            fontAsset = fontAssetPath,
        )

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(GSON.toJson(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            if (dayAssetPath.isNotEmpty() && dayMediaFile != null) {
                zip.putNextEntry(ZipEntry(dayAssetPath))
                zip.write(dayMediaFile.readBytes())
                zip.closeEntry()
            }
            if (nightAssetPath.isNotEmpty() && nightMediaFile != null) {
                zip.putNextEntry(ZipEntry(nightAssetPath))
                zip.write(nightMediaFile.readBytes())
                zip.closeEntry()
            }
            if (fontAssetPath.isNotEmpty() && fontFile != null) {
                zip.putNextEntry(ZipEntry(fontAssetPath))
                zip.write(fontFile.readBytes())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun decodeFromBytes(
        zipBytes: ByteArray,
        existingNames: Set<String> = emptySet(),
        maxTotalBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES,
    ): ImportedSkinPack {
        if (zipBytes.size < 4 || zipBytes[0] != 0x50.toByte() || zipBytes[1] != 0x4B.toByte()) {
            throw IOException("无效的皮肤包文件（非 ZIP 归档）")
        }

        val entries = linkedMapOf<String, ByteArray>()
        var totalBytes = 0L
        var entryCount = 0

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                entryCount += 1
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw IOException("皮肤包内文件数量超出上限（最多 $MAX_ENTRY_COUNT 个）")
                }
                val normalized = normalizeSafeEntryName(entry.name)
                val data = readBoundedBytes(zis, maxTotalBytes - totalBytes)
                totalBytes += data.size
                if (totalBytes > maxTotalBytes) {
                    throw IOException("皮肤包解压体积超过安全上限")
                }
                entries[normalized] = data
                zis.closeEntry()
            }
        }

        val manifestBytes = entries[MANIFEST_ENTRY]
            ?: throw IOException("压缩包中缺少 $MANIFEST_ENTRY，不是有效的动效皮肤包")
        val manifest = GSON.fromJsonObject<SkinManifest>(manifestBytes.toString(Charsets.UTF_8))
            .getOrElse { throw IOException("皮肤包清单解析失败", it) }
        if (manifest.schemaVersion !in 1..SCHEMA_VERSION) {
            throw IOException("不支持的皮肤包版本：${manifest.schemaVersion}")
        }

        val dayAssetKey = manifest.dayMediaAsset.trim().takeIf { it.isNotEmpty() }?.let(::normalizeSafeEntryName)
        val nightAssetKey = manifest.nightMediaAsset.trim().takeIf { it.isNotEmpty() }?.let(::normalizeSafeEntryName)
        val fontAssetKey = manifest.fontAsset.trim().takeIf { it.isNotEmpty() }?.let(::normalizeSafeEntryName)

        var dayBytes: ByteArray? = null
        var dayFileName = ""
        var nightBytes: ByteArray? = null
        var nightFileName = ""
        var detectedKind: ReadingSkinMediaKind? = null

        if (dayAssetKey != null) {
            val raw = entries[dayAssetKey]
                ?: throw IOException("皮肤包缺少声明的日间素材：$dayAssetKey")
            if (raw.size > MAX_SINGLE_MEDIA_BYTES) {
                throw IOException("日间素材体积过大")
            }
            val detected = detectMediaByMagic(raw)
                ?: throw IOException("日间素材格式不受支持或已损坏")
            dayBytes = raw
            dayFileName = "day.${detected.extension}"
            detectedKind = detected.kind
        }

        if (nightAssetKey != null) {
            val raw = entries[nightAssetKey]
                ?: throw IOException("皮肤包缺少声明的夜间素材：$nightAssetKey")
            if (raw.size > MAX_SINGLE_MEDIA_BYTES) {
                throw IOException("夜间素材体积过大")
            }
            val detected = detectMediaByMagic(raw)
                ?: throw IOException("夜间素材格式不受支持或已损坏")
            nightBytes = raw
            nightFileName = "night.${detected.extension}"
            if (detectedKind == null) detectedKind = detected.kind
        }

        var fontBytes: ByteArray? = null
        var fontFileName = ""
        if (fontAssetKey != null) {
            val raw = entries[fontAssetKey]
            if (raw != null && isFontMagicValid(raw)) {
                fontBytes = raw
                fontFileName = sanitizeFileName(fontAssetKey.substringAfterLast('/'), "skin_font.ttf")
            }
        }

        val declaredKind = ReadingSkinMediaKind.fromStoredValue(manifest.mediaKind)
        val resolvedKind = when {
            detectedKind != null -> detectedKind
            declaredKind == ReadingSkinMediaKind.BuiltInVector || declaredKind == ReadingSkinMediaKind.None -> declaredKind
            else -> throw IOException("皮肤包声明使用自定义素材，但包内未包含有效素材文件")
        }

        val resolvedName = allocateUniqueName(
            baseName = manifest.name.trim().ifBlank { "导入动效皮肤" },
            existingNames = existingNames,
        )

        val skin = ReadingSkin(
            id = "custom_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            name = resolvedName,
            isBuiltIn = false,
            mediaKind = resolvedKind,
            vectorMotif = ReadingSkinVectorMotif.fromStoredValue(manifest.vectorMotif),
            dayMediaFile = dayFileName,
            nightMediaFile = nightFileName,
            artPlacement = ReadingSkinArtPlacement.fromStoredValue(manifest.artPlacement),
            artOpacity = manifest.artOpacity.coerceIn(ReadingSkin.MIN_ART_OPACITY, ReadingSkin.MAX_ART_OPACITY),
            particlePreset = ReadingSkinParticlePreset.fromStoredValue(manifest.particlePreset),
            particleDensity = ReadingSkinParticleDensity.fromStoredValue(manifest.particleDensity),
            triggerMode = ReadingSkinTriggerMode.fromStoredValue(manifest.triggerMode),
            chapterFlourishSeconds = if (manifest.chapterFlourishSeconds <= 0) 0 else manifest.chapterFlourishSeconds.coerceIn(2, 20),
            dayPalette = manifest.dayPalette,
            nightPalette = manifest.nightPalette,
            applyPaperPalette = manifest.applyPaperPalette,
            linkMenuPalette = manifest.linkMenuPalette,
            linkedFontName = fontFileName,
        )

        return ImportedSkinPack(
            skin = skin,
            dayMediaBytes = dayBytes,
            dayMediaFileName = dayFileName,
            nightMediaBytes = nightBytes,
            nightMediaFileName = nightFileName,
            fontBytes = fontBytes,
            fontFileName = fontFileName,
        )
    }

    /**
     * Detects supported reading-skin media strictly from header magic bytes (not file extension).
     * Distinguishes static WebP vs animated WebP (`ANIM` chunk inside RIFF WEBP).
     */
    fun detectMediaByMagic(bytes: ByteArray): DetectedMedia? {
        if (bytes.size < 12) return null

        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            return DetectedMedia(ReadingSkinMediaKind.StaticImage, "png")
        }

        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return DetectedMedia(ReadingSkinMediaKind.StaticImage, "jpg")
        }

        // GIF87a / GIF89a
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte() &&
            (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
            bytes[5] == 'a'.code.toByte()
        ) {
            return DetectedMedia(ReadingSkinMediaKind.AnimatedImage, "gif")
        }

        // RIFF....WEBP (check VP8X animation flag or ANIM chunk in first 128 bytes)
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            val isAnimated = isAnimatedWebp(bytes)
            return DetectedMedia(
                kind = if (isAnimated) ReadingSkinMediaKind.AnimatedImage else ReadingSkinMediaKind.StaticImage,
                extension = "webp",
            )
        }

        // ISO-BMFF MP4 / MOV: offset 4..7 == "ftyp"
        if (bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        ) {
            return DetectedMedia(ReadingSkinMediaKind.LoopVideo, "mp4")
        }

        // EBML WebM / MKV: 1A 45 DF A3
        if (bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
        ) {
            return DetectedMedia(ReadingSkinMediaKind.LoopVideo, "webm")
        }

        return null
    }

    private fun isAnimatedWebp(bytes: ByteArray): Boolean {
        // VP8X header at bytes 12..15 with animation bit (0x02) at byte 20
        if (bytes.size >= 21 &&
            bytes[12] == 'V'.code.toByte() && bytes[13] == 'P'.code.toByte() &&
            bytes[14] == '8'.code.toByte() && bytes[15] == 'X'.code.toByte()
        ) {
            if ((bytes[20].toInt() and 0x02) != 0) return true
        }
        val scanLimit = minOf(bytes.size - 4, 256)
        for (i in 12..scanLimit) {
            if (bytes[i] == 'A'.code.toByte() && bytes[i + 1] == 'N'.code.toByte() &&
                bytes[i + 2] == 'I'.code.toByte() && bytes[i + 3] == 'M'.code.toByte()
            ) {
                return true
            }
        }
        return false
    }

    private fun isFontMagicValid(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        // TrueType (00 01 00 00), OpenType (OTTO), TrueType Collection (ttcf), Apple true
        return (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) ||
            (b0 == 'O'.code && b1 == 'T'.code && b2 == 'T'.code && b3 == 'O'.code) ||
            (b0 == 't'.code && b1 == 't'.code && b2 == 'c'.code && b3 == 'f'.code) ||
            (b0 == 't'.code && b1 == 'r'.code && b2 == 'u'.code && b3 == 'e'.code)
    }

    internal fun normalizeSafeEntryName(rawName: String): String {
        val slash = rawName.replace('\\', '/').trimStart('/')
        if (slash.isEmpty() || slash.contains('\u0000')) {
            throw IOException("皮肤包包含非法文件路径：$rawName")
        }
        val segments = slash.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            throw IOException("检测到非法相对路径（Zip-Slip 拦截）：$rawName")
        }
        return segments.joinToString("/")
    }

    private fun sanitizeFileName(raw: String, fallback: String): String {
        val cleaned = raw.replace('\\', '/').substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.')
        return cleaned.ifBlank { fallback }
    }

    private fun allocateUniqueName(baseName: String, existingNames: Set<String>): String {
        if (baseName !in existingNames) return baseName
        var suffix = 2
        while ("$baseName ($suffix)" in existingNames) {
            suffix += 1
        }
        return "$baseName ($suffix)"
    }

    private fun readBoundedBytes(zis: ZipInputStream, maxRemaining: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var readTotal = 0L
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            readTotal += n
            if (readTotal > maxRemaining) {
                throw IOException("皮肤包解压体积超过安全上限")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
