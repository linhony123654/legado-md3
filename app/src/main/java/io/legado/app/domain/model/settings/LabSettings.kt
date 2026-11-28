package io.legado.app.domain.model.settings

import io.legado.app.domain.model.ReadingExperiment
import kotlin.math.roundToInt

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
    val bookTransitionStyle: LabBookTransitionStyle = LabBookTransitionStyle.Default,
    val pageTransitionStyle: LabPageTransitionStyle = LabPageTransitionStyle.FollowTheme,
    val animationSpeed: LabAnimationSpeed = LabAnimationSpeed.Standard,
    val bookshelfCardMotion: Boolean = false,
) {
    fun allows(experiment: ReadingExperiment): Boolean = enabled && when (experiment) {
        ReadingExperiment.Recap -> readingRecap
        ReadingExperiment.Character -> characterLookup
        ReadingExperiment.Stage -> novelStage
        ReadingExperiment.Companion -> selectionCompanion
    }

    val effectiveBookTransitionStyle: LabBookTransitionStyle
        get() = if (enabled) bookTransitionStyle else LabBookTransitionStyle.Default

    val effectivePageTransitionStyle: LabPageTransitionStyle
        get() = if (enabled) pageTransitionStyle else LabPageTransitionStyle.FollowTheme

    val effectiveAnimationSpeed: LabAnimationSpeed
        get() = if (enabled) animationSpeed else LabAnimationSpeed.Standard

    val effectiveBookshelfCardMotion: Boolean
        get() = enabled && bookshelfCardMotion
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

enum class LabBookTransitionStyle(val storedValue: String) {
    Default("default"),
    BookFlip3D("book_flip_3d"),
    SpringZoom("spring_zoom"),
    CircularReveal("circular_reveal"),
    SilkParallax("silk_parallax");

    companion object {
        fun fromStoredValue(value: String?): LabBookTransitionStyle =
            entries.firstOrNull { it.storedValue == value } ?: Default
    }
}

enum class LabPageTransitionStyle(val storedValue: String) {
    FollowTheme("follow_theme"),
    Depth3D("depth_3d"),
    FluidSpring("fluid_spring"),
    FloatSheet("float_sheet");

    companion object {
        fun fromStoredValue(value: String?): LabPageTransitionStyle =
            entries.firstOrNull { it.storedValue == value } ?: FollowTheme
    }
}

enum class LabAnimationSpeed(val storedValue: String, val durationScale: Float) {
    Snappy("snappy", 0.75f),
    Standard("standard", 1.0f),
    Cinematic("cinematic", 1.35f);

    fun scaleMillis(baseMillis: Int): Int =
        (baseMillis * durationScale).roundToInt().coerceAtLeast(80)

    fun scaleStiffness(baseStiffness: Float): Float =
        (baseStiffness / (durationScale * durationScale)).coerceIn(80f, 1200f)

    companion object {
        fun fromStoredValue(value: String?): LabAnimationSpeed =
            entries.firstOrNull { it.storedValue == value } ?: Standard
    }
}
