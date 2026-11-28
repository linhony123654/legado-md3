package io.legado.app.domain.gateway

import android.net.Uri
import io.legado.app.domain.model.skin.CustomReadingSkinDraft
import io.legado.app.domain.model.skin.ExistingBackgroundAsset
import io.legado.app.domain.model.skin.ExtractedSkinPalettes
import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinSettings
import kotlinx.coroutines.flow.StateFlow
import java.io.File

interface ReadingSkinGateway {
    val settings: StateFlow<ReadingSkinSettings>
    val currentSettings: ReadingSkinSettings

    suspend fun selectSkin(skinId: String?)

    suspend fun updateSkin(skin: ReadingSkin)

    suspend fun resetBuiltInSkin(skinId: String)

    suspend fun createCustomSkin(
        draft: CustomReadingSkinDraft,
        dayMediaUri: Uri?,
        nightMediaUri: Uri?,
    ): Result<ReadingSkin>

    suspend fun updateCustomSkinMedia(
        skinId: String,
        dayMediaUri: Uri?,
        nightMediaUri: Uri?,
    ): Result<ReadingSkin>

    suspend fun deleteCustomSkin(skinId: String): Boolean

    suspend fun extractPaletteFromUri(uri: Uri): ExtractedSkinPalettes?

    suspend fun listExistingBackgroundImages(): List<ExistingBackgroundAsset>

    suspend fun exportSkinPack(
        skinId: String,
        includeFont: Boolean = true,
    ): Result<Pair<String, ByteArray>>

    suspend fun importSkinPack(bytes: ByteArray): Result<ReadingSkin>

    fun resolveMediaFile(skin: ReadingSkin, isDark: Boolean): File?
}
