package io.legado.app.ui.config.labConfig

import androidx.compose.runtime.Stable
import io.legado.app.domain.model.ReadingExperiment
import io.legado.app.domain.model.settings.EInkWaterRippleSpeed
import io.legado.app.domain.model.settings.LabSettings

@Stable
data class LabConfigUiState(
    val settings: LabSettings = LabSettings(),
    val pageEstimateDiagnosticCount: Int = 0,
    val waterRippleSupported: Boolean = false,
)

sealed interface LabConfigIntent {
    data class SetReadingExperiment(val experiment: ReadingExperiment, val value: Boolean) : LabConfigIntent
    data class SetEnabled(val value: Boolean) : LabConfigIntent
    data class SetEInkDisplay(val value: Boolean) : LabConfigIntent
    data class SetEInkWaterRipple(val value: Boolean) : LabConfigIntent
    data class SetEInkWaterRippleSpeed(val value: EInkWaterRippleSpeed) : LabConfigIntent
    data object ExportPageEstimateDiagnostics : LabConfigIntent
}

sealed interface LabConfigEffect {
    data class SharePageEstimateDiagnostics(val text: String) : LabConfigEffect
}
