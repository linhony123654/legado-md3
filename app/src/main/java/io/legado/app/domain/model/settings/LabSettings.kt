package io.legado.app.domain.model.settings

data class LabSettings(
    val enabled: Boolean = false,
    val eInkDisplay: Boolean = false,
    val eyeProtection: Boolean = false,
    val eInkWaterRipple: Boolean = false,
    val eInkWaterRippleSpeed: EInkWaterRippleSpeed = EInkWaterRippleSpeed.Standard,
)

enum class EInkWaterRippleSpeed(val storedValue: String) {
    Fast("fast"),
    Standard("standard"),
    Slow("slow");

    companion object {
        fun fromStoredValue(value: String?): EInkWaterRippleSpeed =
            entries.firstOrNull { it.storedValue == value } ?: Standard
    }
}
