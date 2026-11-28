package io.legado.app.domain.model.settings

import io.legado.app.domain.model.ReadingExperiment

data class LabSettings(
    val enabled: Boolean = false,
    val eInkDisplay: Boolean = false,
    val eyeProtection: Boolean = false,
    val eInkWaterRipple: Boolean = false,
    val eInkWaterRippleSpeed: EInkWaterRippleSpeed = EInkWaterRippleSpeed.Standard,
    val readingRecap: Boolean = false,
    val characterLookup: Boolean = false,
    val novelStage: Boolean = false,
    val selectionCompanion: Boolean = false,
) {
    fun allows(experiment: ReadingExperiment): Boolean = enabled && when (experiment) {
        ReadingExperiment.Recap -> readingRecap
        ReadingExperiment.Character -> characterLookup
        ReadingExperiment.Stage -> novelStage
        ReadingExperiment.Companion -> selectionCompanion
    }
}

enum class EInkWaterRippleSpeed(val storedValue: String) {
    Fast("fast"),
    Standard("standard"),
    Slow("slow");

    companion object {
        fun fromStoredValue(value: String?): EInkWaterRippleSpeed =
            entries.firstOrNull { it.storedValue == value } ?: Standard
    }
}
