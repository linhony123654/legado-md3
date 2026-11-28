package io.legado.app.ui.book.read.sheet

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.gateway.ReadingSkinGateway
import io.legado.app.domain.model.skin.BuiltInReadingSkins
import io.legado.app.domain.model.skin.CustomReadingSkinDraft
import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinArtPlacement
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinParticleDensity
import io.legado.app.domain.model.skin.ReadingSkinParticlePreset
import io.legado.app.domain.model.skin.ReadingSkinTriggerMode
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch

@Composable
fun ReadingSkinEditorDialog(
    show: Boolean,
    gateway: ReadingSkinGateway,
    editingSkin: ReadingSkin?,
    onSaved: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var skinName by remember(editingSkin) {
        mutableStateOf(editingSkin?.name ?: "")
    }
    var dayMediaUri by remember(editingSkin) { mutableStateOf<Uri?>(null) }
    var nightMediaUri by remember(editingSkin) { mutableStateOf<Uri?>(null) }
    var dayPalette by remember(editingSkin) {
        mutableStateOf(editingSkin?.dayPalette ?: BuiltInReadingSkins.jadeBamboo.dayPalette)
    }
    var nightPalette by remember(editingSkin) {
        mutableStateOf(editingSkin?.nightPalette ?: BuiltInReadingSkins.jadeBamboo.nightPalette)
    }
    var placement by remember(editingSkin) {
        mutableStateOf(editingSkin?.artPlacement ?: ReadingSkinArtPlacement.TopRight)
    }
    var particlePreset by remember(editingSkin) {
        mutableStateOf(editingSkin?.particlePreset ?: ReadingSkinParticlePreset.GoldenMotes)
    }
    var triggerMode by remember(editingSkin) {
        mutableStateOf(editingSkin?.triggerMode ?: ReadingSkinTriggerMode.ChapterStartOnly)
    }
    var extractingPalette by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val dayMediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        dayMediaUri = uri
        scope.launch {
            extractingPalette = true
            val extracted = gateway.extractPaletteFromUri(uri)
            if (extracted != null) {
                dayPalette = extracted.dayPalette
                if (nightMediaUri == null) {
                    nightPalette = extracted.nightPalette
                }
            }
            extractingPalette = false
        }
    }

    val nightMediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        nightMediaUri = uri
        scope.launch {
            extractingPalette = true
            val extracted = gateway.extractPaletteFromUri(uri)
            if (extracted != null) {
                nightPalette = extracted.nightPalette
            }
            extractingPalette = false
        }
    }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(
            if (editingSkin == null) R.string.reading_skin_editor_title_new
            else R.string.reading_skin_editor_title_edit
        ),
        contentWindowInsets = { WindowInsets.navigationBars },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = skinName,
                onValueChange = { skinName = it },
                label = { Text(stringResource(R.string.reading_skin_name_label)) },
                placeholder = { Text(stringResource(R.string.reading_skin_name_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Day media picker
            MediaPickerCard(
                title = stringResource(R.string.reading_skin_day_media),
                subtitle = when {
                    dayMediaUri != null -> stringResource(R.string.reading_skin_media_selected)
                    !editingSkin?.dayMediaFile.isNullOrBlank() -> stringResource(R.string.reading_skin_media_existing)
                    else -> stringResource(R.string.reading_skin_media_empty)
                },
                onClick = {
                    dayMediaPicker.launch(arrayOf("image/*", "video/*"))
                },
            )

            // Optional night media picker
            MediaPickerCard(
                title = stringResource(R.string.reading_skin_night_media),
                subtitle = when {
                    nightMediaUri != null -> stringResource(R.string.reading_skin_media_selected)
                    !editingSkin?.nightMediaFile.isNullOrBlank() -> stringResource(R.string.reading_skin_media_existing)
                    else -> stringResource(R.string.reading_skin_media_pick)
                },
                onClick = {
                    nightMediaPicker.launch(arrayOf("image/*", "video/*"))
                },
            )

            // Extracted / preset palette preview + quick theme tone pills
            NormalCard(
                containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
                cornerRadius = 12.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppText(
                            text = if (extractingPalette) {
                                stringResource(R.string.reading_skin_extracting_palette)
                            } else {
                                stringResource(R.string.reading_skin_palette_preview)
                            },
                            style = LegadoTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (extractingPalette) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PaletteDot(Color(dayPalette.paperTopArgb))
                        PaletteDot(Color(dayPalette.menuBgArgb))
                        PaletteDot(Color(dayPalette.accentArgb))
                        Spacer(Modifier.size(8.dp))
                        PaletteDot(Color(nightPalette.paperTopArgb))
                        PaletteDot(Color(nightPalette.menuBgArgb))
                        PaletteDot(Color(nightPalette.accentArgb))
                    }

                    // Quick harmony palette presets from built-ins
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BuiltInReadingSkins.all.forEach { preset ->
                            NormalCard(
                                onClick = {
                                    dayPalette = preset.dayPalette
                                    nightPalette = preset.nightPalette
                                },
                                modifier = Modifier.weight(1f),
                                cornerRadius = 8.dp,
                                containerColor = Color(preset.dayPalette.paperTopArgb),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = Color(preset.dayPalette.accentArgb).copy(alpha = 0.5f),
                                ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = preset.name.take(2),
                                        style = LegadoTheme.typography.labelSmall,
                                        color = Color(preset.dayPalette.textArgb),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Trigger mode selector
            val triggerModes = listOf(
                ReadingSkinTriggerMode.ChapterStartOnly,
                ReadingSkinTriggerMode.ChapterStartHeroAmbient,
                ReadingSkinTriggerMode.AlwaysAmbient,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText(
                    text = stringResource(R.string.reading_skin_trigger_mode),
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                CardTabRow(
                    tabTitles = listOf(
                        stringResource(R.string.reading_skin_trigger_chapter_start),
                        stringResource(R.string.reading_skin_trigger_hero_ambient),
                        stringResource(R.string.reading_skin_trigger_always),
                    ),
                    selectedTabIndex = triggerModes.indexOf(triggerMode).coerceAtLeast(0),
                    onTabSelected = { triggerMode = triggerModes[it] },
                )
            }

            // Placement selector
            val placements = listOf(
                ReadingSkinArtPlacement.TopRight,
                ReadingSkinArtPlacement.FullScreen,
                ReadingSkinArtPlacement.BottomRight,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText(
                    text = stringResource(R.string.reading_skin_placement),
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                CardTabRow(
                    tabTitles = listOf(
                        stringResource(R.string.reading_skin_placement_top_right),
                        stringResource(R.string.reading_skin_placement_full),
                        stringResource(R.string.reading_skin_placement_bottom_right),
                    ),
                    selectedTabIndex = placements.indexOf(placement).coerceAtLeast(0),
                    onTabSelected = { placement = placements[it] },
                )
            }

            // Particle preset selector
            val particles = listOf(
                ReadingSkinParticlePreset.None,
                ReadingSkinParticlePreset.BambooLeaves,
                ReadingSkinParticlePreset.SakuraPetals,
                ReadingSkinParticlePreset.Fireflies,
                ReadingSkinParticlePreset.GoldenMotes,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText(
                    text = stringResource(R.string.reading_skin_particle_preset),
                    style = LegadoTheme.typography.labelMedium,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                )
                CardTabRow(
                    tabTitles = listOf(
                        stringResource(R.string.reading_skin_particle_none),
                        stringResource(R.string.reading_skin_particle_bamboo),
                        stringResource(R.string.reading_skin_particle_sakura),
                        stringResource(R.string.reading_skin_particle_firefly),
                        stringResource(R.string.reading_skin_particle_gold),
                    ),
                    selectedTabIndex = particles.indexOf(particlePreset).coerceAtLeast(0),
                    onTabSelected = { particlePreset = particles[it] },
                )
            }

            Button(
                onClick = {
                    if (saving) return@Button
                    saving = true
                    scope.launch {
                        val result = if (editingSkin == null) {
                            val draft = CustomReadingSkinDraft(
                                name = skinName.trim().ifBlank { "自定义动效皮肤" },
                                mediaKind = if (dayMediaUri == null && nightMediaUri == null) {
                                    ReadingSkinMediaKind.None
                                } else {
                                    ReadingSkinMediaKind.StaticImage
                                },
                                artPlacement = placement,
                                particlePreset = particlePreset,
                                particleDensity = ReadingSkinParticleDensity.Low,
                                triggerMode = triggerMode,
                                dayPalette = dayPalette,
                                nightPalette = nightPalette,
                            )
                            gateway.createCustomSkin(draft, dayMediaUri, nightMediaUri)
                        } else {
                            val updatedBase = editingSkin.copy(
                                name = skinName.trim().ifBlank { editingSkin.name },
                                artPlacement = placement,
                                particlePreset = particlePreset,
                                triggerMode = triggerMode,
                                dayPalette = dayPalette,
                                nightPalette = nightPalette,
                            )
                            gateway.updateSkin(updatedBase)
                            if (dayMediaUri != null || nightMediaUri != null) {
                                gateway.updateCustomSkinMedia(editingSkin.id, dayMediaUri, nightMediaUri)
                            } else {
                                Result.success(updatedBase)
                            }
                        }
                        saving = false
                        result.onSuccess {
                            onSaved()
                        }.onFailure { err ->
                            context.toastOnUi(err.localizedMessage ?: "保存动效皮肤失败")
                        }
                    }
                },
                enabled = !saving && !extractingPalette,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Text(stringResource(R.string.reading_skin_save_apply))
            }
        }
    }
}

@Composable
private fun MediaPickerCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    NormalCard(
        onClick = onClick,
        cornerRadius = 12.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppIcon(
                imageVector = Icons.Default.Image,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = LegadoTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                AppText(
                    text = title,
                    style = LegadoTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AppText(
                    text = subtitle,
                    style = LegadoTheme.typography.labelSmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PaletteDot(color: Color) {
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(color)
            .border(1.dp, LegadoTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), CircleShape),
    )
}
