package io.legado.app.ui.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.domain.model.settings.ThemeSettings

/**
 * Apple HIG control-layer refraction tiers for [ComposeEngine.LiquidGlass].
 * - [Regular]: Primary floating overlays (bottom navigation capsule, detached search orb,
 *   popover menus, reader floating menu, selection toolbar).
 * - [Subtle]: Secondary lightweight floating controls (top-bar orbs, category pill track,
 *   search field, FAB, active switch/slider droplets).
 */
enum class LiquidGlassTier {
    Regular,
    Subtle,
}

/**
 * Resolved optical, color, and performance parameters for the Apple iOS 26-inspired
 * Liquid Glass theme engine ([ComposeEngine.LiquidGlass]).
 */
@Immutable
data class LiquidGlassConfig(
    val isDark: Boolean,
    val isPureBlack: Boolean,
    val opticalSupported: Boolean,
    val refractionStrength: Int,
    val powerSaveMode: Boolean,
    val ambientBackgroundEnabled: Boolean,
    val useApplePalette: Boolean,
    val accentColor: Color,
) {
    /** Normalized refraction strength in 0f..1f; 0f when API < 33. */
    val refractionFactor: Float
        get() = if (opticalSupported) refractionStrength.coerceIn(0, 100) / 100f else 0f

    /** True when AGSL RuntimeShader backdrop lens refraction should run. */
    val lensEnabled: Boolean
        get() = opticalSupported && refractionFactor > 0.02f

    /** Subtle RGB edge chromatic dispersion; disabled in power-save mode or below API 33. */
    val chromaticAberrationEnabled: Boolean
        get() = lensEnabled && !powerSaveMode

    /** Slow ambient gradient drift; frozen to static gradient in power-save mode. */
    val ambientMotionEnabled: Boolean
        get() = ambientBackgroundEnabled && !powerSaveMode

    /**
     * Whisper-light blur keeps the center crystal clear while preserving sharp cover/text
     * contrast for unmistakable outer-rim lens bending and RGB dispersion.
     */
    val floatingBarBlurRadius: Dp
        get() = (2.0f + 2.5f * refractionFactor).dp

    /** Concentrated 8.5..14dp outer-rim refraction ring; center (-sd >= height) stays flat. */
    val floatingBarLensHeight: Dp
        get() = (8.5f + 5.5f * refractionFactor).dp

    /** Strong outer-rim normal bending (24..56dp) so scrolling covers/text visibly curve. */
    val floatingBarLensAmount: Dp
        get() = (24f + 32f * refractionFactor).dp

    val controlBlurRadius: Dp
        get() = (2.0f + 2.0f * refractionFactor).dp

    val controlLensHeight: Dp
        get() = (7.5f + 4.5f * refractionFactor).dp

    val controlLensAmount: Dp
        get() = (18f + 22f * refractionFactor).dp

    val pillBlurRadius: Dp
        get() = (1.5f + 1.5f * refractionFactor).dp

    /** Keeps the central 30+ dp of the 50dp Liquid Pill completely distortion-free. */
    val pillLensHeight: Dp
        get() = (7.5f + 3.0f * refractionFactor).dp

    val pillLensAmount: Dp
        get() = (20f + 18f * refractionFactor).dp

    /** Translucent readability tint for Regular floating glass (low alpha on API 33+ for optical clarity). */
    val floatingSurfaceTint: Color
        get() = when {
            isDark && isPureBlack -> Color(0xFF0E121B).copy(alpha = if (opticalSupported) 0.24f else 0.84f)
            isDark -> Color(0xFF141824).copy(alpha = if (opticalSupported) 0.22f else 0.82f)
            else -> Color(0xFFFFFFFF).copy(alpha = if (opticalSupported) 0.28f else 0.86f)
        }

    /** Translucent tint for Subtle floating controls (top-bar orbs, pills, search bar). */
    val controlSurfaceTint: Color
        get() = when {
            isDark -> Color(0xFF171D2B).copy(alpha = if (opticalSupported) 0.28f else 0.80f)
            else -> Color(0xFFFFFFFF).copy(alpha = if (opticalSupported) 0.34f else 0.86f)
        }

    /** Resting selected pill / bubble tint drawn over sampled tab content (kept low-alpha so icons stay vivid). */
    val activeBubbleTint: Color
        get() = if (isDark) {
            Color.White.copy(alpha = 0.13f)
        } else {
            accentColor.copy(alpha = 0.11f)
        }

    /** Lightweight content-layer card tint (no offscreen sampling for 120fps scroll & HIG separation). */
    val cardSurfaceTint: Color
        get() = when {
            isDark && isPureBlack -> Color(0xFF13161F).copy(alpha = 0.78f)
            isDark -> Color(0xFF1A1E2B).copy(alpha = 0.70f)
            else -> Color(0xFFFFFFFF).copy(alpha = 0.72f)
        }

    /** Elevated modal sheet / dialog / popover glass container tint. */
    val sheetSurfaceTint: Color
        get() = when {
            isDark && isPureBlack -> Color(0xFF12151E).copy(alpha = 0.86f)
            isDark -> Color(0xFF191D2A).copy(alpha = 0.84f)
            else -> Color(0xFFF9FBFF).copy(alpha = 0.86f)
        }

    /** Ultra-light wet gloss sheen for Tier-1 refracting floating glass (doesn't wash out refraction). */
    fun floatingSheenBrush(): Brush = if (isDark) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.06f),
            0.32f to Color.White.copy(alpha = 0.015f),
            1f to Color.Transparent,
        )
    } else {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.24f),
            0.38f to Color.White.copy(alpha = 0.06f),
            1f to Color.Transparent,
        )
    }

    /** Soft internal top-to-bottom sheen for restrained Tier-2 content cards. */
    fun cardSheenBrush(): Brush = if (isDark) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.045f),
            0.32f to Color.White.copy(alpha = 0.01f),
            1f to Color.Transparent,
        )
    } else {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.42f),
            0.40f to Color.White.copy(alpha = 0.10f),
            1f to Color.Transparent,
        )
    }

    /**
     * 45-degree directional specular rim highlight for floating control-layer glass:
     * bright top-left peak (35-45% dark / 82% light), fading sharply to 5-8% along the
     * bottom-left/top-right diagonal valley, with a crisp bottom-right counter-reflection.
     */
    fun floatingRimBrush(emphasized: Boolean = false): Brush {
        val boost = if (emphasized) 1.12f else 1f
        return if (isDark) {
            Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (0.40f * boost).coerceAtMost(0.46f)),
                0.24f to Color.White.copy(alpha = (0.14f * boost).coerceAtMost(0.18f)),
                0.50f to Color.White.copy(alpha = 0.06f),
                0.76f to Color.White.copy(alpha = (0.14f * boost).coerceAtMost(0.18f)),
                1.00f to Color.White.copy(alpha = (0.35f * boost).coerceAtMost(0.42f)),
            )
        } else {
            Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (0.84f * boost).coerceAtMost(0.92f)),
                0.24f to Color.White.copy(alpha = (0.28f * boost).coerceAtMost(0.36f)),
                0.50f to Color.White.copy(alpha = 0.08f),
                0.76f to Color.White.copy(alpha = (0.24f * boost).coerceAtMost(0.32f)),
                1.00f to Color.White.copy(alpha = (0.72f * boost).coerceAtMost(0.80f)),
            )
        }
    }

    /**
     * Restrained 45-degree directional rim for underlying content-layer cards (Home, Explore, Me),
     * intentionally much softer than [floatingRimBrush] so floating controls separate cleanly in depth.
     */
    fun cardRimBrush(): Brush = if (isDark) {
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.15f),
            0.28f to Color.White.copy(alpha = 0.05f),
            0.50f to Color.White.copy(alpha = 0.025f),
            0.74f to Color.White.copy(alpha = 0.045f),
            1.00f to Color.White.copy(alpha = 0.11f),
        )
    } else {
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.52f),
            0.28f to Color.White.copy(alpha = 0.14f),
            0.50f to Color(0xFF9EB0CC).copy(alpha = 0.08f),
            0.74f to Color.White.copy(alpha = 0.14f),
            1.00f to Color.White.copy(alpha = 0.36f),
        )
    }

    /** Alias for floating control rim highlight. */
    fun rimHighlightBrush(emphasized: Boolean = false): Brush = floatingRimBrush(emphasized)

    /** Subtle hairline divider matching iOS grouped settings aesthetics. */
    val groupedDividerColor: Color
        get() = if (isDark) Color.White.copy(alpha = 0.10f) else Color(0xFF1C2434).copy(alpha = 0.08f)

    /** Soft diffused shadow color for floating glass panels and cards. */
    val shadowColor: Color
        get() = if (isDark) Color.Black.copy(alpha = 0.42f) else Color(0xFF0E1B33).copy(alpha = 0.10f)

    /** iOS switch active green (when using Apple native palette) or theme accent otherwise. */
    val switchCheckedTrackColor: Color
        get() = if (useApplePalette) {
            if (isDark) Color(0xFF30D158) else Color(0xFF34C759)
        } else {
            accentColor
        }

    companion object {
        fun from(
            themeSettings: ThemeSettings,
            isDark: Boolean,
            accentColor: Color,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): LiquidGlassConfig = LiquidGlassConfig(
            isDark = isDark,
            isPureBlack = themeSettings.isPureBlack,
            opticalSupported = sdkInt >= Build.VERSION_CODES.TIRAMISU,
            refractionStrength = themeSettings.liquidGlassRefractionStrength.coerceIn(0, 100),
            powerSaveMode = themeSettings.liquidGlassPowerSaveMode,
            ambientBackgroundEnabled = themeSettings.liquidGlassAmbientBackground,
            useApplePalette = themeSettings.liquidGlassUseApplePalette,
            accentColor = accentColor,
        )
    }
}

val LocalLiquidGlassConfig = staticCompositionLocalOf<LiquidGlassConfig?> { null }

/** Returns the active [LiquidGlassConfig] when the Liquid Glass engine is enabled, or null. */
val currentLiquidGlassConfig: LiquidGlassConfig?
    @Composable
    @ReadOnlyComposable
    get() = LocalLiquidGlassConfig.current

@Composable
internal fun ProvideLiquidGlassTheme(
    isDark: Boolean,
    accentColor: Color,
    content: @Composable () -> Unit,
) {
    val themeSettings = LocalAppUiConfiguration.current.theme
    val config = remember(
        isDark,
        themeSettings.isPureBlack,
        themeSettings.liquidGlassRefractionStrength,
        themeSettings.liquidGlassPowerSaveMode,
        themeSettings.liquidGlassAmbientBackground,
        themeSettings.liquidGlassUseApplePalette,
        accentColor,
    ) {
        LiquidGlassConfig.from(
            themeSettings = themeSettings,
            isDark = isDark,
            accentColor = accentColor,
        )
    }
    CompositionLocalProvider(LocalLiquidGlassConfig provides config, content = content)
}

/**
 * Apple iOS 26-inspired default color scheme for [ComposeEngine.LiquidGlass].
 * Light mode uses crisp cool-pearl surfaces and Apple System Blue (#007AFF);
 * Dark mode uses deep obsidian surfaces and Apple Dark Blue (#0A84FF) to let
 * 360-degree glass rim highlights stand out cleanly.
 */
internal fun liquidGlassDefaultColorScheme(
    isDark: Boolean,
    isAmoled: Boolean = false,
): ColorScheme {
    if (isDark) {
        val bg = if (isAmoled) Color(0xFF000000) else Color(0xFF090C14)
        val surface = if (isAmoled) Color(0xFF05070C) else Color(0xFF0F131E)
        val cardLowest = if (isAmoled) Color(0xFF080A10) else Color(0xFF121622)
        val cardLow = if (isAmoled) Color(0xFF10131C) else Color(0xFF171C28)
        val card = if (isAmoled) Color(0xFF161A26) else Color(0xFF1C2130)
        val cardHigh = if (isAmoled) Color(0xFF1E2332) else Color(0xFF23293A)
        val cardHighest = if (isAmoled) Color(0xFF282E40) else Color(0xFF2D3549)
        return darkColorScheme(
            primary = Color(0xFF0A84FF),
            onPrimary = Color.White,
            primaryContainer = Color(0xFF103A6B),
            onPrimaryContainer = Color(0xFFD6EAFF),
            inversePrimary = Color(0xFF007AFF),
            secondary = Color(0xFF64D2FF),
            onSecondary = Color(0xFF002433),
            secondaryContainer = Color(0xFF1E2B42),
            onSecondaryContainer = Color(0xFFDCEEFF),
            tertiary = Color(0xFFBF5AF2),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFF3A1E4F),
            onTertiaryContainer = Color(0xFFF3D9FF),
            background = bg,
            onBackground = Color(0xFFF5F7FB),
            surface = surface,
            onSurface = Color(0xFFF5F7FB),
            surfaceVariant = cardHigh,
            onSurfaceVariant = Color(0xFFA7B0C4),
            surfaceTint = Color.Transparent,
            inverseSurface = Color(0xFFF2F4F8),
            inverseOnSurface = Color(0xFF14171F),
            error = Color(0xFFFF453A),
            onError = Color.White,
            errorContainer = Color(0xFF5C1514),
            onErrorContainer = Color(0xFFFFDAD6),
            outline = Color(0xFF4B556B),
            outlineVariant = Color(0xFF2C3345),
            scrim = Color.Black,
            surfaceBright = cardHighest,
            surfaceDim = bg,
            surfaceContainerLowest = cardLowest,
            surfaceContainerLow = cardLow,
            surfaceContainer = card,
            surfaceContainerHigh = cardHigh,
            surfaceContainerHighest = cardHighest,
        )
    }
    return lightColorScheme(
        primary = Color(0xFF007AFF),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD9ECFF),
        onPrimaryContainer = Color(0xFF00326B),
        inversePrimary = Color(0xFF64B5FF),
        secondary = Color(0xFF5856D6),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE5EBFA),
        onSecondaryContainer = Color(0xFF1B2B4B),
        tertiary = Color(0xFFAF52DE),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFF3E4FC),
        onTertiaryContainer = Color(0xFF45165E),
        background = Color(0xFFF1F4F9),
        onBackground = Color(0xFF11141B),
        surface = Color(0xFFF5F7FB),
        onSurface = Color(0xFF11141B),
        surfaceVariant = Color(0xFFE5EAF3),
        onSurfaceVariant = Color(0xFF525B6D),
        surfaceTint = Color.Transparent,
        inverseSurface = Color(0xFF1C202B),
        inverseOnSurface = Color(0xFFF5F7FB),
        error = Color(0xFFFF3B30),
        onError = Color.White,
        errorContainer = Color(0xFFFFE5E3),
        onErrorContainer = Color(0xFF7A120C),
        outline = Color(0xFF98A3B8),
        outlineVariant = Color(0xFFD5DCE8),
        scrim = Color.Black,
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFE4E9F2),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFAFBFD),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFEEF2F8),
        surfaceContainerHighest = Color(0xFFE3E9F3),
    )
}
