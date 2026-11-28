package io.legado.app.ui.config.labConfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.domain.gateway.LabSettingsGateway
import io.legado.app.domain.model.ReadingExperiment
import io.legado.app.help.eink.SmartOsPageTurnEffect
import io.legado.app.ui.book.read.pageestimate.LocalPageEstimateMetrics
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LabConfigViewModel(
    private val settingsGateway: LabSettingsGateway,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        LabConfigUiState(
            settings = settingsGateway.currentSettings,
            pageEstimateDiagnosticCount = LocalPageEstimateMetrics.size(),
            waterRippleSupported = SmartOsPageTurnEffect.isSupported,
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<LabConfigEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsGateway.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
    }

    fun onIntent(intent: LabConfigIntent) {
        if (intent is LabConfigIntent.ExportPageEstimateDiagnostics) {
            _effects.tryEmit(
                LabConfigEffect.SharePageEstimateDiagnostics(LocalPageEstimateMetrics.export())
            )
            return
        }
        viewModelScope.launch {
            settingsGateway.update { settings ->
                when (intent) {
                    is LabConfigIntent.SetReadingExperiment -> when (intent.experiment) {
                        ReadingExperiment.Recap -> settings.copy(readingRecap = intent.value)
                        ReadingExperiment.Character -> settings.copy(characterLookup = intent.value)
                        ReadingExperiment.Stage -> settings.copy(novelStage = intent.value)
                        ReadingExperiment.Companion -> settings.copy(selectionCompanion = intent.value)
                    }
                    is LabConfigIntent.SetEnabled -> settings.copy(enabled = intent.value)
                    is LabConfigIntent.SetEInkDisplay -> settings.copy(eInkDisplay = intent.value)
                    is LabConfigIntent.SetEInkWaterRipple ->
                        settings.copy(eInkWaterRipple = intent.value)
                    is LabConfigIntent.SetEInkWaterRippleSpeed ->
                        settings.copy(eInkWaterRippleSpeed = intent.value)
                    is LabConfigIntent.SetBookTransitionStyle ->
                        settings.copy(bookTransitionStyle = intent.value)
                    is LabConfigIntent.SetPageTransitionStyle ->
                        settings.copy(pageTransitionStyle = intent.value)
                    is LabConfigIntent.SetAnimationSpeed ->
                        settings.copy(animationSpeed = intent.value)
                    is LabConfigIntent.SetBookshelfCardMotion ->
                        settings.copy(bookshelfCardMotion = intent.value)
                    LabConfigIntent.ExportPageEstimateDiagnostics -> settings
                }
            }
        }
    }
}
