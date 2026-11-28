package io.legado.app.domain.model.skin

import androidx.annotation.Keep

/**
 * Controls when the animated reading skin's hero artwork and particles appear.
 * Default is [ChapterStartOnly] to keep body pages 100% distraction-free.
 */
enum class ReadingSkinTriggerMode(val storedValue: String) {
    /** Hero artwork + gentle particle flourish only on chapter page 1 (pageIndex == 0). */
    ChapterStartOnly("chapter_start_only"),
    /** Hero artwork only on chapter page 1, plus ultra-sparse soft margin sparkles throughout. */
    ChapterStartHeroAmbient("chapter_start_hero_ambient"),
    /** Artwork / animated media and soft particles persist gently across all pages. */
    AlwaysAmbient("always_ambient");

    companion object {
        fun fromStoredValue(value: String?): ReadingSkinTriggerMode =
            entries.firstOrNull { it.storedValue == value } ?: ChapterStartOnly
    }
}

enum class ReadingSkinArtPlacement(val storedValue: String) {
    /** Qidian-style chapter header corner (upper-right) with soft radial feathering. */
    TopRight("top_right"),
    /** Subtle full-screen atmospheric backdrop. */
    FullScreen("full_screen"),
    /** Soft lower-right corner motif. */
    BottomRight("bottom_right");

    companion object {
        fun fromStoredValue(value: String?): ReadingSkinArtPlacement =
            entries.firstOrNull { it.storedValue == value } ?: TopRight
    }
}

enum class ReadingSkinMediaKind(val storedValue: String) {
    BuiltInVector("builtin_vector"),
    StaticImage("static_image"),
    AnimatedImage("animated_image"),
    LoopVideo("loop_video"),
    None("none");

    companion object {
        fun fromStoredValue(value: String?): ReadingSkinMediaKind =
            entries.firstOrNull { it.storedValue == value } ?: BuiltInVector
    }
}

enum class ReadingSkinVectorMotif(val storedValue: String) {
    JadeBamboo("jade_bamboo"),
    SakuraBreeze("sakura_breeze"),
    InkMist("ink_mist"),
    StarlitFirefly("starlit_firefly"),
    AutumnMaple("autumn_maple");

    companion object {
        fun fromStoredValue(value: String?): ReadingSkinVectorMotif =
            entries.firstOrNull { it.storedValue == value } ?: JadeBamboo
    }
}

enum class ReadingSkinParticlePreset(val storedValue: String) {
    None("none"),
    BambooLeaves("bamboo_leaves"),
    SakuraPetals("sakura_petals"),
    Fireflies("fireflies"),
    SoftRain("soft_rain"),
    GoldenMotes("golden_motes");

    companion object {
        fun fromStoredValue(value: String?): ReadingSkinParticlePreset =
            entries.firstOrNull { it.storedValue == value } ?: None
    }
}

enum class ReadingSkinParticleDensity(val storedValue: String, val maxCount: Int) {
    Low("low", 8),
    Medium("medium", 14),
    High("high", 22);

    companion object {
        fun fromStoredValue(value: String?): ReadingSkinParticleDensity =
            entries.firstOrNull { it.storedValue == value } ?: Low
    }
}

@Keep
data class ReadingSkinPalette(
    val paperTopArgb: Int,
    val paperBottomArgb: Int,
    val textArgb: Int,
    val tipArgb: Int,
    val menuBgArgb: Int,
    val menuContainerArgb: Int,
    val accentArgb: Int,
    val darkStatusIcon: Boolean,
)

@Keep
data class ReadingSkin(
    val id: String,
    val name: String,
    val isBuiltIn: Boolean = false,
    val mediaKind: ReadingSkinMediaKind = ReadingSkinMediaKind.BuiltInVector,
    val vectorMotif: ReadingSkinVectorMotif = ReadingSkinVectorMotif.JadeBamboo,
    /** Relative file name inside filesDir/reading_skins/<id>/ when custom media is used. */
    val dayMediaFile: String = "",
    val nightMediaFile: String = "",
    val artPlacement: ReadingSkinArtPlacement = ReadingSkinArtPlacement.TopRight,
    val artOpacity: Float = 0.36f,
    val particlePreset: ReadingSkinParticlePreset = ReadingSkinParticlePreset.BambooLeaves,
    val particleDensity: ReadingSkinParticleDensity = ReadingSkinParticleDensity.Low,
    val triggerMode: ReadingSkinTriggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
    /**
     * Seconds to play chapter-opening particle flourish before settling calmly.
     * 0 means keep gentle low-rate motion while staying on page 1 (still stops on page 2+).
     */
    val chapterFlourishSeconds: Int = 6,
    val dayPalette: ReadingSkinPalette,
    val nightPalette: ReadingSkinPalette,
    val applyPaperPalette: Boolean = true,
    val linkMenuPalette: Boolean = true,
    /** Optional font filename installed in app font directory. */
    val linkedFontName: String = "",
) {
    val safeArtOpacity: Float
        get() = artOpacity.coerceIn(MIN_ART_OPACITY, MAX_ART_OPACITY)

    val safeFlourishSeconds: Int
        get() = when {
            chapterFlourishSeconds <= 0 -> 0
            else -> chapterFlourishSeconds.coerceIn(2, 20)
        }

    fun paletteFor(isDark: Boolean): ReadingSkinPalette =
        if (isDark) nightPalette else dayPalette

    fun mediaFileFor(isDark: Boolean): String =
        if (isDark) nightMediaFile.ifBlank { dayMediaFile } else dayMediaFile

    companion object {
        const val MIN_ART_OPACITY = 0.10f
        const val MAX_ART_OPACITY = 0.65f
    }
}

data class ExtractedSkinPalettes(
    val seedArgb: Int,
    val dayPalette: ReadingSkinPalette,
    val nightPalette: ReadingSkinPalette,
)

data class ExistingBackgroundAsset(
    val path: String,
    val name: String,
)

data class CustomReadingSkinDraft(
    val name: String,
    val mediaKind: ReadingSkinMediaKind,
    val vectorMotif: ReadingSkinVectorMotif = ReadingSkinVectorMotif.JadeBamboo,
    val artPlacement: ReadingSkinArtPlacement = ReadingSkinArtPlacement.TopRight,
    val artOpacity: Float = 0.34f,
    val particlePreset: ReadingSkinParticlePreset = ReadingSkinParticlePreset.GoldenMotes,
    val particleDensity: ReadingSkinParticleDensity = ReadingSkinParticleDensity.Low,
    val triggerMode: ReadingSkinTriggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
    val chapterFlourishSeconds: Int = 6,
    val dayPalette: ReadingSkinPalette,
    val nightPalette: ReadingSkinPalette,
    val applyPaperPalette: Boolean = true,
    val linkMenuPalette: Boolean = true,
    val linkedFontName: String = "",
)

data class ReadingSkinSettings(
    val activeSkinId: String? = null,
    val skins: List<ReadingSkin> = BuiltInReadingSkins.all,
) {
    val activeSkin: ReadingSkin?
        get() = activeSkinId?.let { id -> skins.firstOrNull { it.id == id } }

    fun effectiveFor(isEInkMode: Boolean): ReadingSkin? =
        if (isEInkMode) null else activeSkin
}
