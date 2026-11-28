package io.legado.app.ui.config.labConfig

import io.legado.app.feature.settings.search.SearchableSetting
import io.legado.app.feature.settings.search.SearchableSettingsList
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.domain.model.ReadingExperiment
import io.legado.app.domain.model.settings.EInkWaterRippleSpeed
import io.legado.app.domain.model.settings.LabAnimationSpeed
import io.legado.app.domain.model.settings.LabBookTransitionStyle
import io.legado.app.domain.model.settings.LabPageTransitionStyle
import io.legado.app.domain.model.settings.LabSettings
import io.legado.app.ui.main.CircularRevealShape
import io.legado.app.ui.main.maxRevealRadius
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.DropdownListSettingItem
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.koin.androidx.compose.koinViewModel
import kotlin.math.sin

@Composable
fun LabConfigRouteScreen(
    onBackClick: () -> Unit,
    viewModel: LabConfigViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.lab_page_estimate_diagnostics_share_title)
    LaunchedEffect(viewModel) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                is LabConfigEffect.SharePageEstimateDiagnostics -> {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        putExtra(Intent.EXTRA_TEXT, effect.text)
                        type = "text/plain"
                    }
                    context.startActivity(Intent.createChooser(sendIntent, shareTitle))
                }
            }
        }
    }
    LabConfigScreen(
        state = viewModel.uiState.collectAsStateWithLifecycle().value,
        onIntent = viewModel::onIntent,
        onBackClick = onBackClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabConfigScreen(
    state: LabConfigUiState,
    onIntent: (LabConfigIntent) -> Unit,
    onBackClick: () -> Unit,
) {
    val settings = state.settings
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.lab_setting),
                scrollBehavior = scrollBehavior,
                navigationIcon = { TopBarNavigationButton(onClick = onBackClick) },
            )
        },
    ) { paddingValues ->
        SearchableSettingsList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPadding(
                top = paddingValues.calculateTopPadding(),
                bottom = 120.dp,
            ),
        ) {
            item {
                SplicedColumnGroup {
                    SearchableSetting("lab.lab_enabled_title") {
                        SwitchSettingItem(
                            title = stringResource(R.string.lab_enabled_title),
                            description = stringResource(R.string.lab_enabled_summary),
                            checked = settings.enabled,
                            onCheckedChange = { onIntent(LabConfigIntent.SetEnabled(it)) },
                        )
                    }
                }
                AnimatedVisibility(visible = settings.enabled) {
                    SplicedColumnGroup(title = stringResource(R.string.lab_display)) {
                        SearchableSetting("lab.lab_eink_display_title") {
                            SwitchSettingItem(
                                title = stringResource(R.string.lab_eink_display_title),
                                description = stringResource(R.string.lab_eink_display_summary),
                                checked = settings.eInkDisplay,
                                onCheckedChange = { onIntent(LabConfigIntent.SetEInkDisplay(it)) },
                            )
                        }
                        if (settings.eInkDisplay) {
                            HintText(R.string.lab_eink_display_hint)
                        }
                    }
                }
                AnimatedVisibility(visible = settings.enabled && state.waterRippleSupported) {
                    SplicedColumnGroup(title = stringResource(R.string.lab_eink_water_ripple_group)) {
                        SearchableSetting("lab.lab_eink_water_ripple_title") {
                            SwitchSettingItem(
                                title = stringResource(R.string.lab_eink_water_ripple_title),
                                description = stringResource(R.string.lab_eink_water_ripple_summary),
                                checked = settings.eInkWaterRipple,
                                onCheckedChange = { onIntent(LabConfigIntent.SetEInkWaterRipple(it)) },
                            )
                        }
                        if (settings.eInkWaterRipple) {
                            SearchableSetting("lab.lab_eink_water_ripple_speed_title") {
                                DropdownListSettingItem(
                                    title = stringResource(R.string.lab_eink_water_ripple_speed_title),
                                    selectedValue = settings.eInkWaterRippleSpeed.storedValue,
                                    displayEntries = arrayOf(
                                        stringResource(R.string.lab_eink_water_ripple_speed_fast),
                                        stringResource(R.string.lab_eink_water_ripple_speed_standard),
                                        stringResource(R.string.lab_eink_water_ripple_speed_slow),
                                    ),
                                    entryValues = arrayOf("fast", "standard", "slow"),
                                    onValueChange = {
                                        onIntent(
                                            LabConfigIntent.SetEInkWaterRippleSpeed(
                                                EInkWaterRippleSpeed.fromStoredValue(it)
                                            )
                                        )
                                    },
                                )
                            }
                            HintText(R.string.lab_eink_water_ripple_hint)
                        }
                    }
                }
                AnimatedVisibility(visible = settings.enabled) {
                    SplicedColumnGroup(title = stringResource(R.string.lab_motion_group)) {
                        SearchableSetting("lab.lab_book_transition_style_title") {
                            DropdownListSettingItem(
                                title = stringResource(R.string.lab_book_transition_style_title),
                                description = stringResource(R.string.lab_book_transition_style_summary),
                                selectedValue = settings.bookTransitionStyle.storedValue,
                                displayEntries = arrayOf(
                                    stringResource(R.string.lab_book_transition_default),
                                    stringResource(R.string.lab_book_transition_book_flip_3d),
                                    stringResource(R.string.lab_book_transition_spring_zoom),
                                    stringResource(R.string.lab_book_transition_circular_reveal),
                                    stringResource(R.string.lab_book_transition_silk_parallax),
                                ),
                                entryValues = arrayOf(
                                    LabBookTransitionStyle.Default.storedValue,
                                    LabBookTransitionStyle.BookFlip3D.storedValue,
                                    LabBookTransitionStyle.SpringZoom.storedValue,
                                    LabBookTransitionStyle.CircularReveal.storedValue,
                                    LabBookTransitionStyle.SilkParallax.storedValue,
                                ),
                                onValueChange = {
                                    onIntent(
                                        LabConfigIntent.SetBookTransitionStyle(
                                            LabBookTransitionStyle.fromStoredValue(it)
                                        )
                                    )
                                },
                            )
                        }
                        LabBookTransitionPreviewCard(
                            style = settings.bookTransitionStyle,
                            speed = settings.animationSpeed,
                        )
                        SearchableSetting("lab.lab_page_transition_style_title") {
                            DropdownListSettingItem(
                                title = stringResource(R.string.lab_page_transition_style_title),
                                description = stringResource(R.string.lab_page_transition_style_summary),
                                selectedValue = settings.pageTransitionStyle.storedValue,
                                displayEntries = arrayOf(
                                    stringResource(R.string.lab_page_transition_follow_theme),
                                    stringResource(R.string.lab_page_transition_depth_3d),
                                    stringResource(R.string.lab_page_transition_fluid_spring),
                                    stringResource(R.string.lab_page_transition_float_sheet),
                                ),
                                entryValues = arrayOf(
                                    LabPageTransitionStyle.FollowTheme.storedValue,
                                    LabPageTransitionStyle.Depth3D.storedValue,
                                    LabPageTransitionStyle.FluidSpring.storedValue,
                                    LabPageTransitionStyle.FloatSheet.storedValue,
                                ),
                                onValueChange = {
                                    onIntent(
                                        LabConfigIntent.SetPageTransitionStyle(
                                            LabPageTransitionStyle.fromStoredValue(it)
                                        )
                                    )
                                },
                            )
                        }
                        SearchableSetting("lab.lab_animation_speed_title") {
                            DropdownListSettingItem(
                                title = stringResource(R.string.lab_animation_speed_title),
                                description = stringResource(R.string.lab_animation_speed_summary),
                                selectedValue = settings.animationSpeed.storedValue,
                                displayEntries = arrayOf(
                                    stringResource(R.string.lab_animation_speed_snappy),
                                    stringResource(R.string.lab_animation_speed_standard),
                                    stringResource(R.string.lab_animation_speed_cinematic),
                                ),
                                entryValues = arrayOf(
                                    LabAnimationSpeed.Snappy.storedValue,
                                    LabAnimationSpeed.Standard.storedValue,
                                    LabAnimationSpeed.Cinematic.storedValue,
                                ),
                                onValueChange = {
                                    onIntent(
                                        LabConfigIntent.SetAnimationSpeed(
                                            LabAnimationSpeed.fromStoredValue(it)
                                        )
                                    )
                                },
                            )
                        }
                        SearchableSetting("lab.lab_bookshelf_card_motion_title") {
                            SwitchSettingItem(
                                title = stringResource(R.string.lab_bookshelf_card_motion_title),
                                description = stringResource(R.string.lab_bookshelf_card_motion_summary),
                                checked = settings.bookshelfCardMotion,
                                onCheckedChange = {
                                    onIntent(LabConfigIntent.SetBookshelfCardMotion(it))
                                },
                            )
                        }
                        if (
                            settings.bookTransitionStyle != LabBookTransitionStyle.Default ||
                            settings.pageTransitionStyle != LabPageTransitionStyle.FollowTheme ||
                            settings.bookshelfCardMotion
                        ) {
                            HintText(R.string.lab_motion_hint)
                        }
                        HintText(R.string.lab_motion_skin_hint)
                    }
                }
                AnimatedVisibility(visible = settings.enabled) {
                    SplicedColumnGroup(title = stringResource(R.string.experiment_group)) {
                        SearchableSetting("lab.experiment_recap") {
                            ExperimentSwitch(
                                ReadingExperiment.Recap,
                                R.string.experiment_recap,
                                R.string.experiment_recap_description,
                                settings,
                                onIntent,
                            )
                        }
                        SearchableSetting("lab.experiment_character") {
                            ExperimentSwitch(
                                ReadingExperiment.Character,
                                R.string.experiment_character,
                                R.string.experiment_character_description,
                                settings,
                                onIntent,
                            )
                        }
                        SearchableSetting("lab.experiment_stage") {
                            ExperimentSwitch(
                                ReadingExperiment.Stage,
                                R.string.experiment_stage,
                                R.string.experiment_stage_description,
                                settings,
                                onIntent,
                            )
                        }
                        SearchableSetting("lab.experiment_companion") {
                            ExperimentSwitch(
                                ReadingExperiment.Companion,
                                R.string.experiment_companion,
                                R.string.experiment_companion_description,
                                settings,
                                onIntent,
                            )
                        }
                    }
                }
                SplicedColumnGroup(title = stringResource(R.string.lab_diagnostics)) {
                    SearchableSetting("lab.lab_page_estimate_diagnostics_title") {
                        ClickableSettingItem(
                            title = stringResource(R.string.lab_page_estimate_diagnostics_title),
                            description = stringResource(
                                R.string.lab_page_estimate_diagnostics_summary
                            ),
                            option = stringResource(
                                R.string.lab_page_estimate_diagnostics_count,
                                state.pageEstimateDiagnosticCount,
                            ),
                            onClick = {
                                onIntent(LabConfigIntent.ExportPageEstimateDiagnostics)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HintText(textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = LegadoTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun ExperimentSwitch(
    experiment: ReadingExperiment,
    title: Int,
    description: Int,
    settings: LabSettings,
    onIntent: (LabConfigIntent) -> Unit,
) {
    SwitchSettingItem(
        title = stringResource(title),
        description = stringResource(description),
        checked = settings.allows(experiment),
        onCheckedChange = { onIntent(LabConfigIntent.SetReadingExperiment(experiment, it)) },
    )
}

private val PreviewDecelerateEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

@Composable
private fun LabBookTransitionPreviewCard(
    style: LabBookTransitionStyle,
    speed: LabAnimationSpeed,
) {
    var opened by remember { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(style, speed) {
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        opened = true
        delay((speed.scaleMillis(580) + 520).toLong())
        opened = false
    }

    val openProgressState = animateFloatAsState(
        targetValue = if (opened) 1f else 0f,
        animationSpec = when (style) {
            LabBookTransitionStyle.SpringZoom -> spring(
                dampingRatio = 0.72f,
                stiffness = speed.scaleStiffness(250f),
            )
            else -> tween(
                durationMillis = speed.scaleMillis(560),
                easing = PreviewDecelerateEasing,
            )
        },
        label = "lab-motion-preview-progress",
    )
    val showReaderLayer by remember(openProgressState) {
        derivedStateOf { openProgressState.value > 0.01f }
    }

    val revealShape = remember(openProgressState) {
        CircularRevealShape(
            progress = { openProgressState.value },
            origin = null,
        )
    }

    val stageShape = RoundedCornerShape(14.dp)
    val badgeText = stringResource(
        if (opened) R.string.lab_motion_preview_close else R.string.lab_motion_preview_open
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .height(152.dp)
            .clip(stageShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                shape = stageShape,
            )
            .clickable(role = Role.Button) { opened = !opened },
    ) {
        // Layer 1: Miniature bookshelf backdrop receding while book opens
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 22.dp)
                .graphicsLayer {
                    val p = openProgressState.value.coerceIn(0f, 1f)
                    val s = 1f - 0.08f * p
                    scaleX = s
                    scaleY = s
                    alpha = 1f - 0.35f * p
                },
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PreviewMiniBookCover(
                modifier = Modifier
                    .width(56.dp)
                    .height(82.dp),
                colors = listOf(
                    MaterialTheme.colorScheme.secondaryContainer,
                    MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
                isFeatured = false,
            )
            PreviewMiniBookCover(
                modifier = Modifier
                    .width(66.dp)
                    .height(96.dp),
                colors = listOf(
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.tertiary,
                ),
                isFeatured = true,
            )
            PreviewMiniBookCover(
                modifier = Modifier
                    .width(56.dp)
                    .height(82.dp),
                colors = listOf(
                    MaterialTheme.colorScheme.tertiaryContainer,
                    MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
                isFeatured = false,
            )
        }

        // Layer 2: Opening / closing miniature reader page driven by selected Lab style
        if (showReaderLayer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = openProgressState.value.coerceIn(0f, 1.1f)
                        val clamped = p.coerceIn(0f, 1f)
                        val closed = 1f - clamped
                        when (style) {
                            LabBookTransitionStyle.Default -> {
                                val s = 0.94f + 0.06f * clamped
                                scaleX = s
                                scaleY = s
                                alpha = clamped
                            }
                            LabBookTransitionStyle.BookFlip3D -> {
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                cameraDistance = 12f * density
                                rotationY = -62f * closed
                                scaleX = 0.58f + 0.42f * clamped
                                scaleY = 0.80f + 0.20f * clamped
                                alpha = (clamped * 3f).coerceIn(0f, 1f)
                                shadowElevation = 18.dp.toPx() * sin(clamped * Math.PI).toFloat().coerceAtLeast(0f)
                            }
                            LabBookTransitionStyle.SpringZoom -> {
                                scaleX = 0.36f + 0.64f * p
                                scaleY = 0.54f + 0.46f * p
                                alpha = (clamped * 2.4f).coerceIn(0f, 1f)
                                shadowElevation = 16.dp.toPx() * closed
                            }
                            LabBookTransitionStyle.CircularReveal -> {
                                if (clamped < 0.998f) {
                                    shape = revealShape
                                    clip = true
                                }
                            }
                            LabBookTransitionStyle.SilkParallax -> {
                                transformOrigin = TransformOrigin(0.5f, 0.85f)
                                cameraDistance = 14f * density
                                rotationX = 16f * closed
                                translationY = 26.dp.toPx() * closed
                                val s = 0.86f + 0.14f * clamped
                                scaleX = s
                                scaleY = s
                                alpha = (clamped * 2.2f).coerceIn(0f, 1f)
                                shadowElevation = 16.dp.toPx() * closed
                            }
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        val p = openProgressState.value.coerceIn(0f, 1f)
                        val arc = sin(p * Math.PI).toFloat().coerceIn(0f, 1f)
                        when (style) {
                            LabBookTransitionStyle.BookFlip3D -> if (arc > 0.01f) {
                                val spineW = (size.width * 0.18f).coerceAtMost(48.dp.toPx())
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.32f * arc),
                                            Color.Transparent,
                                        ),
                                        startX = 0f,
                                        endX = spineW,
                                    ),
                                    size = Size(spineW, size.height),
                                )
                                val sheenX = size.width * p
                                val sheenW = size.width * 0.30f
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.20f * arc),
                                            Color.Transparent,
                                        ),
                                        startX = sheenX - sheenW / 2f,
                                        endX = sheenX + sheenW / 2f,
                                    ),
                                )
                            }
                            LabBookTransitionStyle.CircularReveal -> if (p in 0.03f..0.97f) {
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val r = maxRevealRadius(size, center) * p
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.42f * arc),
                                    radius = r,
                                    center = center,
                                    style = Stroke(width = 2.5.dp.toPx()),
                                )
                            }
                            else -> Unit
                        }
                    }
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.lab_motion_preview_chapter),
                        style = LegadoTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val lineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
                    listOf(0.95f, 0.88f, 0.92f, 0.64f).forEach { fraction ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(7.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(lineColor),
                        )
                    }
                }
            }
        }

        // Layer 3: Interactive pill indicator
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp),
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
            border = BorderStroke(
                0.5.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            ),
        ) {
            Text(
                text = badgeText,
                style = LegadoTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun PreviewMiniBookCover(
    modifier: Modifier,
    colors: List<Color>,
    isFeatured: Boolean,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.verticalGradient(colors))
            .border(
                width = if (isFeatured) 1.dp else 0.5.dp,
                color = Color.White.copy(alpha = if (isFeatured) 0.35f else 0.16f),
                shape = shape,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(5.dp)
                .background(Color.Black.copy(alpha = 0.16f)),
        )
        if (isFeatured) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 10.dp, end = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.85f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.55f)),
                )
            }
        }
    }
}
