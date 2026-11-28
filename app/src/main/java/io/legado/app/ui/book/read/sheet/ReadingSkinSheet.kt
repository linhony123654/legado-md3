package io.legado.app.ui.book.read.sheet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.legado.app.R
import io.legado.app.domain.gateway.ReadingSkinGateway
import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinArtPlacement
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinParticleDensity
import io.legado.app.domain.model.skin.ReadingSkinParticlePreset
import io.legado.app.domain.model.skin.ReadingSkinSettings
import io.legado.app.domain.model.skin.ReadingSkinTriggerMode
import io.legado.app.feature.reader.skin.drawBuiltInSkinArtwork
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.card.CompactCardCornerRadius
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.card.TextCard
import io.legado.app.ui.widget.components.card.resolveBaseCardShape
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.menu.AppChoiceDropdown
import io.legado.app.ui.widget.components.menu.AppChoiceOption
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.TinySettingItem
import io.legado.app.ui.widget.components.settingItem.TinySliderSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.share
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
fun ReadingSkinSheet(
    show: Boolean,
    gateway: ReadingSkinGateway,
    settings: ReadingSkinSettings,
    isDarkTheme: Boolean,
    isEInkMode: Boolean,
    onReplayChapterFlourish: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val activeSkin = settings.activeSkin
    val customSkins = remember(settings.skins) { settings.skins.filterNot { it.isBuiltIn } }
    val builtInSkins = remember(settings.skins) { settings.skins.filter { it.isBuiltIn } }
    // Show custom skins right after "Off" so newly created skins are immediately visible on screen
    val orderedGallerySkins = remember(customSkins, builtInSkins) { customSkins + builtInSkins }

    var showEditor by remember { mutableStateOf(false) }
    var editingSkin by remember { mutableStateOf<ReadingSkin?>(null) }
    var pendingDeleteSkin by remember { mutableStateOf<ReadingSkin?>(null) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }

    val galleryListState = rememberLazyListState()
    LaunchedEffect(activeSkin?.id, orderedGallerySkins.size, showEditor) {
        if (showEditor) return@LaunchedEffect
        val activeId = activeSkin?.id ?: return@LaunchedEffect
        val skinIdx = orderedGallerySkins.indexOfFirst { it.id == activeId }
        if (skinIdx >= 0) {
            // +1 accounts for the leading "Off" card
            galleryListState.animateScrollToItem((skinIdx + 1).coerceAtLeast(0))
        }
    }

    val importPackLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("无法读取文件")
                    gateway.importSkinPack(bytes).getOrThrow()
                }
            }
            result.onSuccess { imported ->
                onReplayChapterFlourish()
                context.toastOnUi(
                    resources.getString(R.string.reading_skin_import_success, imported.name)
                )
            }.onFailure { err ->
                context.toastOnUi(
                    resources.getString(
                        R.string.reading_skin_import_failed,
                        err.localizedMessage ?: err.javaClass.simpleName,
                    )
                )
            }
        }
    }

    val exportPackLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("无法写入导出文件")
                }
            }
            result.onSuccess {
                context.toastOnUi(resources.getString(R.string.reading_skin_export_success))
            }.onFailure { err ->
                context.toastOnUi(
                    resources.getString(
                        R.string.reading_skin_export_failed,
                        err.localizedMessage ?: err.javaClass.simpleName,
                    )
                )
            }
        }
    }

    val sheetTitle = if (showEditor) {
        stringResource(
            if (editingSkin == null) R.string.reading_skin_editor_title_new
            else R.string.reading_skin_editor_title_edit
        )
    } else {
        stringResource(R.string.reading_skin_title)
    }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = {
            if (showEditor) {
                showEditor = false
                editingSkin = null
            } else {
                onDismissRequest()
            }
        },
        title = sheetTitle,
        contentWindowInsets = { WindowInsets.navigationBars },
    ) {
        if (showEditor) {
            ReadingSkinEditorContent(
                gateway = gateway,
                editingSkin = editingSkin,
                onSaved = {
                    showEditor = false
                    editingSkin = null
                    onReplayChapterFlourish()
                },
                onCancel = {
                    showEditor = false
                    editingSkin = null
                },
            )
            return@AppModalBottomSheet
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isEInkMode) {
                NormalCard(
                    containerColor = LegadoTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    cornerRadius = 10.dp,
                ) {
                    AppText(
                        text = stringResource(R.string.reading_skin_eink_hint),
                        style = LegadoTheme.typography.bodySmall,
                        color = LegadoTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Top quick actions: New / Import / Replay chapter flourish
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SkinActionTile(
                    title = stringResource(R.string.reading_skin_new),
                    icon = Icons.Default.Add,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        editingSkin = null
                        showEditor = true
                    },
                )
                SkinActionTile(
                    title = stringResource(R.string.reading_skin_import),
                    icon = Icons.Default.Download,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        importPackLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                )
                if (activeSkin != null) {
                    SkinActionTile(
                        title = stringResource(R.string.reading_skin_replay),
                        icon = Icons.Default.PlayArrow,
                        modifier = Modifier.weight(1f),
                        onClick = onReplayChapterFlourish,
                    )
                }
            }

            // Horizontal skin gallery with live miniature previews (custom skins appear first!)
            LazyRow(
                state = galleryListState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                item(key = "skin_off") {
                    SkinOffCard(
                        selected = activeSkin == null,
                        onClick = {
                            scope.launch { gateway.selectSkin(null) }
                        },
                    )
                }
                items(orderedGallerySkins, key = { it.id }) { skin ->
                    SkinPreviewCard(
                        skin = skin,
                        selected = activeSkin?.id == skin.id,
                        isDarkTheme = isDarkTheme,
                        mediaFile = gateway.resolveMediaFile(skin, isDarkTheme),
                        onClick = {
                            scope.launch {
                                gateway.selectSkin(skin.id)
                                onReplayChapterFlourish()
                            }
                        },
                    )
                }
            }

            // Dedicated "My Custom Skins" section for effortless viewing, editing, and deleting
            if (customSkins.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppText(
                        text = stringResource(R.string.reading_skin_my_custom_section, customSkins.size),
                        style = LegadoTheme.typography.labelMedium,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                    customSkins.forEach { customSkin ->
                        CustomSkinManageRow(
                            skin = customSkin,
                            isSelected = activeSkin?.id == customSkin.id,
                            isDarkTheme = isDarkTheme,
                            mediaFile = gateway.resolveMediaFile(customSkin, isDarkTheme),
                            onSelect = {
                                scope.launch {
                                    gateway.selectSkin(customSkin.id)
                                    onReplayChapterFlourish()
                                }
                            },
                            onEdit = {
                                editingSkin = customSkin
                                showEditor = true
                            },
                            onDelete = { pendingDeleteSkin = customSkin },
                        )
                    }
                }
            }

            if (activeSkin != null) {
                val updateCurrent: ((ReadingSkin) -> ReadingSkin) -> Unit = { transform ->
                    scope.launch {
                        gateway.updateSkin(transform(activeSkin))
                    }
                }

                // Crystal-clear switch to keep the user's original reading background image
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TinySwitchSettingItem(
                        title = stringResource(R.string.reading_skin_keep_original_bg),
                        checked = !activeSkin.applyPaperPalette,
                        onCheckedChange = { keepOriginal ->
                            updateCurrent { it.copy(applyPaperPalette = !keepOriginal) }
                        },
                    )
                    AppText(
                        text = stringResource(R.string.reading_skin_keep_original_bg_hint),
                        style = LegadoTheme.typography.labelSmall,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                // Trigger mode (Chapter-Start-Only default!)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppText(
                        text = stringResource(R.string.reading_skin_trigger_mode),
                        style = LegadoTheme.typography.labelMedium,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                    val triggerModes = listOf(
                        ReadingSkinTriggerMode.ChapterStartOnly,
                        ReadingSkinTriggerMode.ChapterStartHeroAmbient,
                        ReadingSkinTriggerMode.AlwaysAmbient,
                    )
                    CardTabRow(
                        tabTitles = listOf(
                            stringResource(R.string.reading_skin_trigger_chapter_start),
                            stringResource(R.string.reading_skin_trigger_hero_ambient),
                            stringResource(R.string.reading_skin_trigger_always),
                        ),
                        selectedTabIndex = triggerModes.indexOf(activeSkin.triggerMode).coerceAtLeast(0),
                        onTabSelected = { idx ->
                            updateCurrent { it.copy(triggerMode = triggerModes[idx]) }
                            onReplayChapterFlourish()
                        },
                    )
                    if (activeSkin.triggerMode == ReadingSkinTriggerMode.ChapterStartOnly) {
                        AppText(
                            text = stringResource(R.string.reading_skin_trigger_chapter_hint),
                            style = LegadoTheme.typography.labelSmall,
                            color = LegadoTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }

                // Chapter-opening flourish duration when ChapterStartOnly
                if (activeSkin.triggerMode == ReadingSkinTriggerMode.ChapterStartOnly) {
                    val durations = listOf(3, 6, 10, 0)
                    val durationLabels = listOf(
                        stringResource(R.string.reading_skin_flourish_3s),
                        stringResource(R.string.reading_skin_flourish_6s),
                        stringResource(R.string.reading_skin_flourish_10s),
                        stringResource(R.string.reading_skin_flourish_loop),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppText(
                            text = stringResource(R.string.reading_skin_flourish_duration),
                            style = LegadoTheme.typography.labelMedium,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                        )
                        CardTabRow(
                            tabTitles = durationLabels,
                            selectedTabIndex = durations.indexOf(activeSkin.safeFlourishSeconds)
                                .let { if (it >= 0) it else 1 },
                            onTabSelected = { idx ->
                                updateCurrent { it.copy(chapterFlourishSeconds = durations[idx]) }
                                onReplayChapterFlourish()
                            },
                        )
                    }
                }

                // Particle preset + density row
                val cardShape = resolveBaseCardShape(CompactCardCornerRadius)
                val particleOptions = listOf(
                    ReadingSkinParticlePreset.None to stringResource(R.string.reading_skin_particle_none),
                    ReadingSkinParticlePreset.BambooLeaves to stringResource(R.string.reading_skin_particle_bamboo),
                    ReadingSkinParticlePreset.SakuraPetals to stringResource(R.string.reading_skin_particle_sakura),
                    ReadingSkinParticlePreset.Fireflies to stringResource(R.string.reading_skin_particle_firefly),
                    ReadingSkinParticlePreset.SoftRain to stringResource(R.string.reading_skin_particle_rain),
                    ReadingSkinParticlePreset.GoldenMotes to stringResource(R.string.reading_skin_particle_gold),
                )
                val densityOptions = listOf(
                    ReadingSkinParticleDensity.Low to stringResource(R.string.reading_skin_density_low),
                    ReadingSkinParticleDensity.Medium to stringResource(R.string.reading_skin_density_medium),
                    ReadingSkinParticleDensity.High to stringResource(R.string.reading_skin_density_high),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppChoiceDropdown(
                        options = particleOptions.map { (p, label) ->
                            AppChoiceOption(id = p.storedValue, label = label)
                        }.toImmutableList(),
                        selectedId = activeSkin.particlePreset.storedValue,
                        onSelect = { id ->
                            updateCurrent {
                                it.copy(particlePreset = ReadingSkinParticlePreset.fromStoredValue(id))
                            }
                            onReplayChapterFlourish()
                        },
                        title = stringResource(R.string.reading_skin_particle_preset),
                        compact = true,
                        triggerShape = cardShape,
                        modifier = Modifier.weight(1.25f),
                    ) {
                        TinySettingItem(
                            title = stringResource(R.string.reading_skin_particle_preset),
                            modifier = this.modifier.fillMaxWidth(),
                            trailingContent = {
                                TextCard(
                                    cornerRadius = 8.dp,
                                    horizontalPadding = 8.dp,
                                    verticalPadding = 4.dp,
                                    text = particleOptions.firstOrNull { it.first == activeSkin.particlePreset }?.second.orEmpty(),
                                    backgroundColor = LegadoTheme.colorScheme.surfaceContainerLow,
                                    contentColor = LegadoTheme.colorScheme.onSurface,
                                )
                            },
                        )
                    }

                    AppChoiceDropdown(
                        options = densityOptions.map { (d, label) ->
                            AppChoiceOption(id = d.storedValue, label = label)
                        }.toImmutableList(),
                        selectedId = activeSkin.particleDensity.storedValue,
                        onSelect = { id ->
                            updateCurrent {
                                it.copy(particleDensity = ReadingSkinParticleDensity.fromStoredValue(id))
                            }
                            onReplayChapterFlourish()
                        },
                        title = stringResource(R.string.reading_skin_particle_density),
                        compact = true,
                        triggerShape = cardShape,
                        modifier = Modifier.weight(0.95f),
                    ) {
                        TinySettingItem(
                            title = stringResource(R.string.reading_skin_particle_density),
                            modifier = this.modifier.fillMaxWidth(),
                            trailingContent = {
                                TextCard(
                                    cornerRadius = 8.dp,
                                    horizontalPadding = 8.dp,
                                    verticalPadding = 4.dp,
                                    text = densityOptions.firstOrNull { it.first == activeSkin.particleDensity }?.second.orEmpty(),
                                    backgroundColor = LegadoTheme.colorScheme.surfaceContainerLow,
                                    contentColor = LegadoTheme.colorScheme.onSurface,
                                )
                            },
                        )
                    }
                }

                // Artwork placement + opacity
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppText(
                        text = stringResource(R.string.reading_skin_placement),
                        style = LegadoTheme.typography.labelMedium,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                    val placements = listOf(
                        ReadingSkinArtPlacement.TopRight,
                        ReadingSkinArtPlacement.FullScreen,
                        ReadingSkinArtPlacement.BottomRight,
                    )
                    CardTabRow(
                        tabTitles = listOf(
                            stringResource(R.string.reading_skin_placement_top_right),
                            stringResource(R.string.reading_skin_placement_full),
                            stringResource(R.string.reading_skin_placement_bottom_right),
                        ),
                        selectedTabIndex = placements.indexOf(activeSkin.artPlacement).coerceAtLeast(0),
                        onTabSelected = { idx ->
                            updateCurrent { it.copy(artPlacement = placements[idx]) }
                        },
                    )
                }

                TinySliderSettingItem(
                    title = stringResource(R.string.reading_skin_art_opacity),
                    value = (activeSkin.safeArtOpacity * 100f).roundToInt().toFloat(),
                    valueRange = 10f..65f,
                    steps = 54,
                    onValueChange = { pct ->
                        updateCurrent { it.copy(artOpacity = (pct / 100f).coerceIn(0.10f, 0.65f)) }
                    },
                )

                // Menu palette linkage switch
                TinySwitchSettingItem(
                    title = stringResource(R.string.reading_skin_link_menu),
                    checked = activeSkin.linkMenuPalette,
                    onCheckedChange = { checked ->
                        updateCurrent { it.copy(linkMenuPalette = checked) }
                    },
                )

                // Export / Share / Reset or Edit & Delete row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SkinActionTile(
                        title = stringResource(R.string.reading_skin_export_zip),
                        icon = Icons.Default.Upload,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                gateway.exportSkinPack(activeSkin.id).onSuccess { (fileName, bytes) ->
                                    pendingExportBytes = bytes
                                    exportPackLauncher.launch(fileName)
                                }.onFailure { err ->
                                    context.toastOnUi(
                                        resources.getString(
                                            R.string.reading_skin_export_failed,
                                            err.localizedMessage ?: err.javaClass.simpleName,
                                        )
                                    )
                                }
                            }
                        },
                    )
                    SkinActionTile(
                        title = stringResource(R.string.reading_skin_share_zip),
                        icon = Icons.Default.Share,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                gateway.exportSkinPack(activeSkin.id).onSuccess { (fileName, bytes) ->
                                    val cacheFile = withContext(Dispatchers.IO) {
                                        File(context.cacheDir, fileName).apply { writeBytes(bytes) }
                                    }
                                    context.share(cacheFile, "application/zip", resources.getString(R.string.share))
                                }.onFailure { err ->
                                    context.toastOnUi(
                                        resources.getString(
                                            R.string.reading_skin_export_failed,
                                            err.localizedMessage ?: err.javaClass.simpleName,
                                        )
                                    )
                                }
                            }
                        },
                    )
                    if (activeSkin.isBuiltIn) {
                        SkinActionTile(
                            title = stringResource(R.string.reading_skin_reset_builtin),
                            icon = Icons.Default.Refresh,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                scope.launch {
                                    gateway.resetBuiltInSkin(activeSkin.id)
                                    onReplayChapterFlourish()
                                }
                            },
                        )
                    } else {
                        SkinActionTile(
                            title = stringResource(R.string.reading_skin_edit_media),
                            icon = Icons.Default.Edit,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                editingSkin = activeSkin
                                showEditor = true
                            },
                        )
                        SkinActionTile(
                            title = stringResource(R.string.delete),
                            icon = Icons.Default.Delete,
                            modifier = Modifier.weight(0.85f),
                            onClick = { pendingDeleteSkin = activeSkin },
                        )
                    }
                }
            }
        }
    }

    pendingDeleteSkin?.let { target ->
        AppAlertDialog(
            show = true,
            onDismissRequest = { pendingDeleteSkin = null },
            title = stringResource(R.string.reading_skin_delete_confirm_title),
            text = stringResource(R.string.reading_skin_delete_confirm_msg, target.name),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                pendingDeleteSkin = null
                scope.launch {
                    val deleted = gateway.deleteCustomSkin(target.id)
                    if (deleted) {
                        context.toastOnUi(
                            resources.getString(R.string.reading_skin_delete_success, target.name)
                        )
                    }
                }
            },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { pendingDeleteSkin = null },
        )
    }
}

@Composable
private fun CustomSkinManageRow(
    skin: ReadingSkin,
    isSelected: Boolean,
    isDarkTheme: Boolean,
    mediaFile: File?,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = skin.paletteFor(isDarkTheme)
    val topColor = Color(palette.paperTopArgb)
    val bottomColor = Color(palette.paperBottomArgb)
    val accentColor = Color(palette.accentArgb)

    val mediaTypeLabel = when (skin.mediaKind) {
        ReadingSkinMediaKind.LoopVideo -> stringResource(R.string.reading_skin_media_video_badge)
        ReadingSkinMediaKind.AnimatedImage -> stringResource(R.string.reading_skin_media_gif_badge)
        ReadingSkinMediaKind.StaticImage -> stringResource(R.string.reading_skin_media_image_badge)
        ReadingSkinMediaKind.None -> stringResource(R.string.reading_skin_media_particle_only_badge)
        ReadingSkinMediaKind.BuiltInVector -> stringResource(R.string.reading_skin_custom_badge)
    }
    val modeLabel = when (skin.triggerMode) {
        ReadingSkinTriggerMode.ChapterStartOnly -> stringResource(R.string.reading_skin_trigger_chapter_start)
        ReadingSkinTriggerMode.ChapterStartHeroAmbient -> stringResource(R.string.reading_skin_trigger_hero_ambient)
        ReadingSkinTriggerMode.AlwaysAmbient -> stringResource(R.string.reading_skin_trigger_always)
    }
    val bgLabel = if (!skin.applyPaperPalette) {
        " · ${stringResource(R.string.reading_skin_original_bg_short)}"
    } else ""

    NormalCard(
        onClick = onSelect,
        cornerRadius = 10.dp,
        containerColor = if (isSelected) {
            LegadoTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        } else {
            LegadoTheme.colorScheme.surfaceContainerLow
        },
        border = if (isSelected) {
            BorderStroke(1.dp, LegadoTheme.colorScheme.primary)
        } else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Thumbnail preview
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.verticalGradient(listOf(topColor, bottomColor))),
                contentAlignment = Alignment.Center,
            ) {
                if (mediaFile != null && (skin.mediaKind == ReadingSkinMediaKind.StaticImage ||
                        skin.mediaKind == ReadingSkinMediaKind.AnimatedImage)
                ) {
                    AsyncImage(
                        model = mediaFile,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = mediaTypeLabel.take(2),
                        style = LegadoTheme.typography.labelSmall,
                        color = accentColor,
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppText(
                        text = skin.name,
                        style = LegadoTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(LegadoTheme.colorScheme.primary)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.reading_skin_in_use_badge),
                                style = LegadoTheme.typography.labelSmall,
                                color = LegadoTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
                AppText(
                    text = "$mediaTypeLabel · $modeLabel$bgLabel",
                    style = LegadoTheme.typography.labelSmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onEdit,
                modifier = Modifier.size(34.dp),
            ) {
                AppIcon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = stringResource(R.string.reading_skin_edit_media),
                    modifier = Modifier.size(18.dp),
                    tint = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp),
            ) {
                AppIcon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete),
                    modifier = Modifier.size(18.dp),
                    tint = LegadoTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun SkinOffCard(
    selected: Boolean,
    onClick: () -> Unit,
) {
    NormalCard(
        onClick = onClick,
        modifier = Modifier
            .width(74.dp)
            .height(104.dp),
        cornerRadius = 10.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.75.dp,
            color = if (selected) LegadoTheme.colorScheme.primary else LegadoTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppIcon(
                    imageVector = Icons.Default.Block,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                AppText(
                    text = stringResource(R.string.reading_skin_off),
                    style = LegadoTheme.typography.labelSmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                SelectedSkinCheckBar(modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun SkinPreviewCard(
    skin: ReadingSkin,
    selected: Boolean,
    isDarkTheme: Boolean,
    mediaFile: File?,
    onClick: () -> Unit,
) {
    val palette = skin.paletteFor(isDarkTheme)
    val topColor = Color(palette.paperTopArgb)
    val bottomColor = Color(palette.paperBottomArgb)
    val textColor = Color(palette.textArgb)
    val accentColor = Color(palette.accentArgb)

    NormalCard(
        onClick = onClick,
        modifier = Modifier
            .width(78.dp)
            .height(104.dp),
        cornerRadius = 10.dp,
        containerColor = topColor,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.75.dp,
            color = if (selected) LegadoTheme.colorScheme.primary else accentColor.copy(alpha = 0.35f),
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(topColor, bottomColor))),
        ) {
            when {
                mediaFile != null && (skin.mediaKind == ReadingSkinMediaKind.StaticImage ||
                    skin.mediaKind == ReadingSkinMediaKind.AnimatedImage) -> {
                    AsyncImage(
                        model = mediaFile,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        alpha = 0.62f,
                    )
                }
                skin.mediaKind == ReadingSkinMediaKind.BuiltInVector -> {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawBuiltInSkinArtwork(
                            motif = skin.vectorMotif,
                            placement = ReadingSkinArtPlacement.TopRight,
                            isDark = isDarkTheme,
                            alpha = 0.72f,
                            swayPhase = 0.4f,
                            accentColor = accentColor,
                            anchorTopPx = 0f,
                        )
                    }
                }
                else -> Unit
            }

            // Badge for custom / animated / video skins
            val badgeRes = when {
                skin.mediaKind == ReadingSkinMediaKind.LoopVideo -> R.string.reading_skin_media_video_badge
                skin.mediaKind == ReadingSkinMediaKind.AnimatedImage -> R.string.reading_skin_media_gif_badge
                !skin.isBuiltIn -> R.string.reading_skin_custom_badge
                else -> null
            }
            if (badgeRes != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(accentColor.copy(alpha = 0.85f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = stringResource(badgeRes),
                        style = LegadoTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }

            // Simulated chapter header lines + skin title
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = if (selected) 16.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(textColor.copy(alpha = 0.55f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.82f)
                        .height(2.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(textColor.copy(alpha = 0.25f)),
                )
                Spacer(Modifier.height(2.dp))
                AppText(
                    text = skin.name,
                    style = LegadoTheme.typography.labelSmall,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (selected) {
                SelectedSkinCheckBar(modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun SelectedSkinCheckBar(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp)
            .background(LegadoTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            modifier = Modifier.size(10.dp),
            tint = LegadoTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun SkinActionTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    NormalCard(
        onClick = onClick,
        modifier = modifier,
        cornerRadius = 10.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AppIcon(
                imageVector = icon,
                contentDescription = title,
                modifier = Modifier.size(18.dp),
                tint = LegadoTheme.colorScheme.primary,
            )
            AppText(
                text = title,
                style = LegadoTheme.typography.labelSmall,
                color = LegadoTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
