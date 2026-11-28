package io.legado.app.ui.config.labConfig

import io.legado.app.feature.settings.search.SearchableSetting
import io.legado.app.feature.settings.search.SearchableSettingsList
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.domain.model.ReadingExperiment
import io.legado.app.domain.model.settings.LabSettings
import io.legado.app.domain.model.settings.EInkWaterRippleSpeed
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.DropdownListSettingItem
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel
import kotlinx.coroutines.flow.collectLatest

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
