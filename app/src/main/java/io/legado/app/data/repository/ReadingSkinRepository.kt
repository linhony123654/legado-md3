package io.legado.app.data.repository

import android.content.Context
import android.net.Uri
import androidx.annotation.Keep
import coil3.ImageLoader
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.domain.gateway.ReadingSkinGateway
import io.legado.app.domain.model.ReadingAssetKind
import io.legado.app.domain.model.skin.BuiltInReadingSkins
import io.legado.app.domain.model.skin.CustomReadingSkinDraft
import io.legado.app.domain.model.skin.ExistingBackgroundAsset
import io.legado.app.domain.model.skin.ExtractedSkinPalettes
import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinSettings
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.storage.ReadingAssetDirectory
import io.legado.app.help.storage.installReadingAsset
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.UUID

class ReadingSkinRepository(
    private val context: Context,
    private val imageLoader: ImageLoader,
) : ReadingSkinGateway {

    @Keep
    private data class PersistedSkinsFile(
        val builtInOverrides: Map<String, ReadingSkin> = emptyMap(),
        val customSkins: List<ReadingSkin> = emptyList(),
    )

    private val mutex = Mutex()
    private val skinsRootDir: File get() = File(context.filesDir, "reading_skins")
    private val skinsJsonFile: File get() = File(skinsRootDir, "skins.json")

    private var persisted: PersistedSkinsFile = loadPersistedUnsafe()

    private val _settings = MutableStateFlow(buildSettingsUnsafe())
    override val settings: StateFlow<ReadingSkinSettings> = _settings.asStateFlow()
    override val currentSettings: ReadingSkinSettings get() = _settings.value

    private fun loadPersistedUnsafe(): PersistedSkinsFile {
        val file = skinsJsonFile
        if (!file.isFile) return PersistedSkinsFile()
        return runCatching {
            GSON.fromJsonObject<PersistedSkinsFile>(file.readText()).getOrThrow()
        }.onFailure {
            AppLog.put("读取动效皮肤配置失败", it)
        }.getOrDefault(PersistedSkinsFile())
    }

    private fun savePersistedUnsafe() {
        skinsRootDir.mkdirs()
        FileUtils.writeTextAtomic(skinsJsonFile.absolutePath, GSON.toJson(persisted))
    }

    private fun buildSettingsUnsafe(): ReadingSkinSettings {
        val mergedBuiltIns = BuiltInReadingSkins.all.map { defaultSkin ->
            persisted.builtInOverrides[defaultSkin.id]?.copy(
                id = defaultSkin.id,
                isBuiltIn = true,
            ) ?: defaultSkin
        }
        val allSkins = mergedBuiltIns + persisted.customSkins.map { it.copy(isBuiltIn = false) }
        val activeId = AppConfigStore.getString(PreferKey.activeReadingSkinId)
            ?.takeIf { candidate -> allSkins.any { it.id == candidate } }
        return ReadingSkinSettings(
            activeSkinId = activeId,
            skins = allSkins,
        )
    }

    private fun publishUnsafe() {
        _settings.value = buildSettingsUnsafe()
    }

    override suspend fun selectSkin(skinId: String?) {
        mutex.withLock {
            val validId = skinId?.takeIf { id ->
                buildSettingsUnsafe().skins.any { it.id == id }
            }
            AppConfigStore.putString(PreferKey.activeReadingSkinId, validId)
            publishUnsafe()
        }
    }

    override suspend fun updateSkin(skin: ReadingSkin) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val normalized = skin.copy(
                artOpacity = skin.safeArtOpacity,
                chapterFlourishSeconds = skin.safeFlourishSeconds,
            )
            if (BuiltInReadingSkins.byId(normalized.id) != null) {
                persisted = persisted.copy(
                    builtInOverrides = persisted.builtInOverrides + (normalized.id to normalized.copy(isBuiltIn = true)),
                )
            } else {
                val updatedList = persisted.customSkins.map { existing ->
                    if (existing.id == normalized.id) normalized.copy(isBuiltIn = false) else existing
                }
                persisted = persisted.copy(customSkins = updatedList)
            }
            savePersistedUnsafe()
            publishUnsafe()
        }
    }

    override suspend fun resetBuiltInSkin(skinId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (skinId !in persisted.builtInOverrides) return@withLock
            persisted = persisted.copy(
                builtInOverrides = persisted.builtInOverrides - skinId,
            )
            savePersistedUnsafe()
            publishUnsafe()
        }
    }

    override suspend fun createCustomSkin(
        draft: CustomReadingSkinDraft,
        dayMediaUri: Uri?,
        nightMediaUri: Uri?,
    ): Result<ReadingSkin> = withContext(Dispatchers.IO) {
        runCatching {
            val skinId = "custom_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val skinDir = File(skinsRootDir, skinId).apply { mkdirs() }
            try {
                var dayFileName = ""
                var nightFileName = ""
                var resolvedKind = draft.mediaKind

                if (dayMediaUri != null) {
                    val (bytes, detected) = readAndValidateMediaUri(dayMediaUri)
                    dayFileName = "day.${detected.extension}"
                    File(skinDir, dayFileName).writeBytes(bytes)
                    resolvedKind = detected.kind
                }
                if (nightMediaUri != null) {
                    val (bytes, detected) = readAndValidateMediaUri(nightMediaUri)
                    nightFileName = "night.${detected.extension}"
                    File(skinDir, nightFileName).writeBytes(bytes)
                    if (dayMediaUri == null) resolvedKind = detected.kind
                }

                val created = ReadingSkin(
                    id = skinId,
                    name = draft.name.trim().ifBlank { "自定义动效皮肤" },
                    isBuiltIn = false,
                    mediaKind = resolvedKind,
                    vectorMotif = draft.vectorMotif,
                    dayMediaFile = dayFileName,
                    nightMediaFile = nightFileName,
                    artPlacement = draft.artPlacement,
                    artOpacity = draft.artOpacity.coerceIn(ReadingSkin.MIN_ART_OPACITY, ReadingSkin.MAX_ART_OPACITY),
                    particlePreset = draft.particlePreset,
                    particleDensity = draft.particleDensity,
                    triggerMode = draft.triggerMode,
                    chapterFlourishSeconds = if (draft.chapterFlourishSeconds <= 0) 0 else draft.chapterFlourishSeconds.coerceIn(2, 20),
                    dayPalette = draft.dayPalette,
                    nightPalette = draft.nightPalette,
                    applyPaperPalette = draft.applyPaperPalette,
                    linkMenuPalette = draft.linkMenuPalette,
                    linkedFontName = draft.linkedFontName,
                )

                mutex.withLock {
                    persisted = persisted.copy(customSkins = persisted.customSkins + created)
                    savePersistedUnsafe()
                    AppConfigStore.putString(PreferKey.activeReadingSkinId, created.id)
                    publishUnsafe()
                }
                created
            } catch (t: Throwable) {
                skinDir.deleteRecursively()
                throw t
            }
        }
    }

    override suspend fun updateCustomSkinMedia(
        skinId: String,
        dayMediaUri: Uri?,
        nightMediaUri: Uri?,
    ): Result<ReadingSkin> = withContext(Dispatchers.IO) {
        runCatching {
            val existing = currentSettings.skins.firstOrNull { it.id == skinId && !it.isBuiltIn }
                ?: throw IOException("未找到该自定义皮肤")
            val skinDir = File(skinsRootDir, skinId).apply { mkdirs() }
            var dayFileName = existing.dayMediaFile
            var nightFileName = existing.nightMediaFile
            var kind = existing.mediaKind

            if (dayMediaUri != null) {
                val (bytes, detected) = readAndValidateMediaUri(dayMediaUri)
                if (dayFileName.isNotBlank()) File(skinDir, dayFileName).delete()
                dayFileName = "day.${detected.extension}"
                File(skinDir, dayFileName).writeBytes(bytes)
                kind = detected.kind
            }
            if (nightMediaUri != null) {
                val (bytes, detected) = readAndValidateMediaUri(nightMediaUri)
                if (nightFileName.isNotBlank()) File(skinDir, nightFileName).delete()
                nightFileName = "night.${detected.extension}"
                File(skinDir, nightFileName).writeBytes(bytes)
                if (dayFileName.isBlank()) kind = detected.kind
            }

            val updated = existing.copy(
                mediaKind = kind,
                dayMediaFile = dayFileName,
                nightMediaFile = nightFileName,
            )
            updateSkin(updated)
            updated
        }
    }

    override suspend fun deleteCustomSkin(skinId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (BuiltInReadingSkins.byId(skinId) != null) return@withLock false
            val removed = persisted.customSkins.any { it.id == skinId }
            if (!removed) return@withLock false
            persisted = persisted.copy(
                customSkins = persisted.customSkins.filterNot { it.id == skinId },
            )
            File(skinsRootDir, skinId).deleteRecursively()
            if (AppConfigStore.getString(PreferKey.activeReadingSkinId) == skinId) {
                AppConfigStore.putString(PreferKey.activeReadingSkinId, null)
            }
            savePersistedUnsafe()
            publishUnsafe()
            true
        }
    }

    override suspend fun extractPaletteFromUri(uri: Uri): ExtractedSkinPalettes? {
        val mime = context.contentResolver.getType(uri).orEmpty()
        val isVideo = mime.startsWith("video/", ignoreCase = true) ||
            runCatching {
                openMediaInputStream(uri)?.use { input ->
                    val head = ByteArray(32)
                    val n = input.read(head)
                    if (n > 0) {
                        ReadingSkinPackTransfer.detectMediaByMagic(head.copyOf(n))?.kind ==
                            ReadingSkinMediaKind.LoopVideo
                    } else false
                } ?: false
            }.getOrDefault(false)
        return SkinPaletteExtractor.extractFromUri(
            context = context,
            imageLoader = imageLoader,
            uri = uri,
            isVideo = isVideo,
        )
    }

    override suspend fun listExistingBackgroundImages(): List<ExistingBackgroundAsset> =
        withContext(Dispatchers.IO) {
            val candidates = linkedMapOf<String, Pair<File, Long>>()
            ReadingAssetDirectory.entries
                .filter { it.kind == ReadingAssetKind.Image }
                .forEach { dir ->
                    dir.list(dir.localFolder(context)).forEach { file ->
                        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                        if (file.isFile && file.length() > 0 && canonical !in candidates) {
                            candidates[canonical] = file to file.lastModified()
                        }
                    }
                }
            candidates.values
                .sortedByDescending { it.second }
                .map { (file, _) ->
                    ExistingBackgroundAsset(
                        path = file.absolutePath,
                        name = file.name,
                    )
                }
        }

    override suspend fun exportSkinPack(
        skinId: String,
        includeFont: Boolean,
    ): Result<Pair<String, ByteArray>> = withContext(Dispatchers.IO) {
        runCatching {
            val skin = currentSettings.skins.firstOrNull { it.id == skinId }
                ?: throw IOException("未找到指定的动效皮肤")
            val dayFile = skin.dayMediaFile.takeIf { it.isNotBlank() }?.let {
                File(File(skinsRootDir, skin.id), it).takeIf(File::isFile)
            }
            val nightFile = skin.nightMediaFile.takeIf { it.isNotBlank() }?.let {
                File(File(skinsRootDir, skin.id), it).takeIf(File::isFile)
            }
            val fontFile = if (includeFont && skin.linkedFontName.isNotBlank()) {
                findInstalledFontFile(skin.linkedFontName)
            } else null

            val fileName = ReadingSkinPackTransfer.safeExportFileName(skin.name)
            val bytes = ReadingSkinPackTransfer.exportToBytes(
                skin = skin,
                dayMediaFile = dayFile,
                nightMediaFile = nightFile,
                fontFile = fontFile,
            )
            fileName to bytes
        }
    }

    override suspend fun importSkinPack(bytes: ByteArray): Result<ReadingSkin> =
        withContext(Dispatchers.IO) {
            runCatching {
                val existingNames = currentSettings.skins.mapTo(hashSetOf()) { it.name }
                val pack = ReadingSkinPackTransfer.decodeFromBytes(
                    zipBytes = bytes,
                    existingNames = existingNames,
                )
                val skinDir = File(skinsRootDir, pack.skin.id).apply { mkdirs() }
                try {
                    if (pack.dayMediaBytes != null && pack.dayMediaFileName.isNotBlank()) {
                        File(skinDir, pack.dayMediaFileName).writeBytes(pack.dayMediaBytes)
                    }
                    if (pack.nightMediaBytes != null && pack.nightMediaFileName.isNotBlank()) {
                        File(skinDir, pack.nightMediaFileName).writeBytes(pack.nightMediaBytes)
                    }
                    var finalSkin = pack.skin
                    if (pack.fontBytes != null && pack.fontFileName.isNotBlank()) {
                        val installed = runCatching {
                            installReadingAsset(
                                input = ByteArrayInputStream(pack.fontBytes),
                                destination = context.externalFiles.getFile("font"),
                                kind = ReadingAssetKind.Font,
                                displayName = pack.fontFileName,
                            )
                        }.getOrNull()
                        if (installed != null) {
                            finalSkin = finalSkin.copy(linkedFontName = installed.name)
                        }
                    }

                    mutex.withLock {
                        persisted = persisted.copy(customSkins = persisted.customSkins + finalSkin)
                        savePersistedUnsafe()
                        AppConfigStore.putString(PreferKey.activeReadingSkinId, finalSkin.id)
                        publishUnsafe()
                    }
                    finalSkin
                } catch (t: Throwable) {
                    skinDir.deleteRecursively()
                    throw t
                }
            }
        }

    override fun resolveMediaFile(skin: ReadingSkin, isDark: Boolean): File? {
        val rel = skin.mediaFileFor(isDark).takeIf { it.isNotBlank() } ?: return null
        val file = File(File(skinsRootDir, skin.id), rel)
        return file.takeIf { it.isFile && it.length() > 0 }
    }

    private fun openMediaInputStream(uri: Uri) =
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            File(uri.path!!).takeIf(File::isFile)?.inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }

    private fun readAndValidateMediaUri(uri: Uri): Pair<ByteArray, ReadingSkinPackTransfer.DetectedMedia> {
        val bytes = openMediaInputStream(uri)?.use { input ->
            val max = ReadingSkinPackTransfer.MAX_SINGLE_MEDIA_BYTES.toInt()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > max) {
                    throw IOException("素材体积超过 24 MB 上限，请压缩后再导入")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IOException("无法读取所选素材文件")

        val detected = ReadingSkinPackTransfer.detectMediaByMagic(bytes)
            ?: throw IOException("仅支持 PNG / JPG / WebP / 动态 GIF / MP4 / WebM 素材")
        return bytes to detected
    }

    private fun findInstalledFontFile(fontName: String): File? {
        val externalFont = File(context.externalFiles.getFile("font"), fontName)
        if (externalFont.isFile) return externalFont
        val appFont = File(File(context.filesDir, "font"), fontName)
        return appFont.takeIf(File::isFile)
    }
}
