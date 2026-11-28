package io.legado.app.domain.model.skin

/**
 * Five curated, 100% original procedural reading skins with carefully tuned Day/Night
 * eye-care contrast and non-intrusive chapter-start-only default animations.
 */
object BuiltInReadingSkins {
    const val ID_JADE_BAMBOO = "builtin_jade_bamboo"
    const val ID_SAKURA_BREEZE = "builtin_sakura_breeze"
    const val ID_INK_MIST = "builtin_ink_mist"
    const val ID_STARLIT_FIREFLY = "builtin_starlit_firefly"
    const val ID_AUTUMN_MAPLE = "builtin_autumn_maple"

    val jadeBamboo = ReadingSkin(
        id = ID_JADE_BAMBOO,
        name = "青竹玉韵",
        isBuiltIn = true,
        mediaKind = ReadingSkinMediaKind.BuiltInVector,
        vectorMotif = ReadingSkinVectorMotif.JadeBamboo,
        artPlacement = ReadingSkinArtPlacement.TopRight,
        artOpacity = 0.42f,
        particlePreset = ReadingSkinParticlePreset.BambooLeaves,
        particleDensity = ReadingSkinParticleDensity.Low,
        triggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
        chapterFlourishSeconds = 6,
        dayPalette = ReadingSkinPalette(
            paperTopArgb = 0xFFE5F2E4.toInt(),
            paperBottomArgb = 0xFFD7EAD6.toInt(),
            textArgb = 0xFF1F2B22.toInt(),
            tipArgb = 0xFF5A7260.toInt(),
            menuBgArgb = 0xFFECF5EA.toInt(),
            menuContainerArgb = 0xFFDCECD9.toInt(),
            accentArgb = 0xFF2F6E49.toInt(),
            darkStatusIcon = true,
        ),
        nightPalette = ReadingSkinPalette(
            paperTopArgb = 0xFF121C16.toInt(),
            paperBottomArgb = 0xFF0C1410.toInt(),
            textArgb = 0xFFC3D4C6.toInt(),
            tipArgb = 0xFF7B9480.toInt(),
            menuBgArgb = 0xFF17241D.toInt(),
            menuContainerArgb = 0xFF1F3027.toInt(),
            accentArgb = 0xFF6CC48F.toInt(),
            darkStatusIcon = false,
        ),
    )

    val sakuraBreeze = ReadingSkin(
        id = ID_SAKURA_BREEZE,
        name = "樱落微风",
        isBuiltIn = true,
        mediaKind = ReadingSkinMediaKind.BuiltInVector,
        vectorMotif = ReadingSkinVectorMotif.SakuraBreeze,
        artPlacement = ReadingSkinArtPlacement.TopRight,
        artOpacity = 0.40f,
        particlePreset = ReadingSkinParticlePreset.SakuraPetals,
        particleDensity = ReadingSkinParticleDensity.Low,
        triggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
        chapterFlourishSeconds = 6,
        dayPalette = ReadingSkinPalette(
            paperTopArgb = 0xFFFBF0F3.toInt(),
            paperBottomArgb = 0xFFF3E2E8.toInt(),
            textArgb = 0xFF332329.toInt(),
            tipArgb = 0xFF836470.toInt(),
            menuBgArgb = 0xFFFDF3F6.toInt(),
            menuContainerArgb = 0xFFF5E3EA.toInt(),
            accentArgb = 0xFFB54B6E.toInt(),
            darkStatusIcon = true,
        ),
        nightPalette = ReadingSkinPalette(
            paperTopArgb = 0xFF1B1317.toInt(),
            paperBottomArgb = 0xFF130D10.toInt(),
            textArgb = 0xFFD9C5CC.toInt(),
            tipArgb = 0xFF967A85.toInt(),
            menuBgArgb = 0xFF23181E.toInt(),
            menuContainerArgb = 0xFF2E2028.toInt(),
            accentArgb = 0xFFE88CA8.toInt(),
            darkStatusIcon = false,
        ),
    )

    val inkMist = ReadingSkin(
        id = ID_INK_MIST,
        name = "水墨烟雨",
        isBuiltIn = true,
        mediaKind = ReadingSkinMediaKind.BuiltInVector,
        vectorMotif = ReadingSkinVectorMotif.InkMist,
        artPlacement = ReadingSkinArtPlacement.TopRight,
        artOpacity = 0.38f,
        particlePreset = ReadingSkinParticlePreset.SoftRain,
        particleDensity = ReadingSkinParticleDensity.Low,
        triggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
        chapterFlourishSeconds = 6,
        dayPalette = ReadingSkinPalette(
            paperTopArgb = 0xFFF4F0E7.toInt(),
            paperBottomArgb = 0xFFE7E0D1.toInt(),
            textArgb = 0xFF262624.toInt(),
            tipArgb = 0xFF6B6A64.toInt(),
            menuBgArgb = 0xFFF6F2EA.toInt(),
            menuContainerArgb = 0xFFE9E2D4.toInt(),
            accentArgb = 0xFF475569.toInt(),
            darkStatusIcon = true,
        ),
        nightPalette = ReadingSkinPalette(
            paperTopArgb = 0xFF15171A.toInt(),
            paperBottomArgb = 0xFF0F1114.toInt(),
            textArgb = 0xFFCBCED4.toInt(),
            tipArgb = 0xFF808690.toInt(),
            menuBgArgb = 0xFF1B1E22.toInt(),
            menuContainerArgb = 0xFF24282E.toInt(),
            accentArgb = 0xFF94A3B8.toInt(),
            darkStatusIcon = false,
        ),
    )

    val starlitFirefly = ReadingSkin(
        id = ID_STARLIT_FIREFLY,
        name = "星夜萤火",
        isBuiltIn = true,
        mediaKind = ReadingSkinMediaKind.BuiltInVector,
        vectorMotif = ReadingSkinVectorMotif.StarlitFirefly,
        artPlacement = ReadingSkinArtPlacement.TopRight,
        artOpacity = 0.44f,
        particlePreset = ReadingSkinParticlePreset.Fireflies,
        particleDensity = ReadingSkinParticleDensity.Low,
        triggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
        chapterFlourishSeconds = 6,
        dayPalette = ReadingSkinPalette(
            paperTopArgb = 0xFFECF1F9.toInt(),
            paperBottomArgb = 0xFFDFEAFA.toInt(),
            textArgb = 0xFF1D2736.toInt(),
            tipArgb = 0xFF5A6B85.toInt(),
            menuBgArgb = 0xFFF1F5FB.toInt(),
            menuContainerArgb = 0xFFE1EAF7.toInt(),
            accentArgb = 0xFF3563A8.toInt(),
            darkStatusIcon = true,
        ),
        nightPalette = ReadingSkinPalette(
            paperTopArgb = 0xFF0F1624.toInt(),
            paperBottomArgb = 0xFF090E18.toInt(),
            textArgb = 0xFFC8D6EB.toInt(),
            tipArgb = 0xFF7B8FAD.toInt(),
            menuBgArgb = 0xFF151E30.toInt(),
            menuContainerArgb = 0xFF1E2A42.toInt(),
            accentArgb = 0xFF7AB2FF.toInt(),
            darkStatusIcon = false,
        ),
    )

    val autumnMaple = ReadingSkin(
        id = ID_AUTUMN_MAPLE,
        name = "金秋枫笺",
        isBuiltIn = true,
        mediaKind = ReadingSkinMediaKind.BuiltInVector,
        vectorMotif = ReadingSkinVectorMotif.AutumnMaple,
        artPlacement = ReadingSkinArtPlacement.TopRight,
        artOpacity = 0.40f,
        particlePreset = ReadingSkinParticlePreset.GoldenMotes,
        particleDensity = ReadingSkinParticleDensity.Low,
        triggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
        chapterFlourishSeconds = 6,
        dayPalette = ReadingSkinPalette(
            paperTopArgb = 0xFFF8EFDC.toInt(),
            paperBottomArgb = 0xFFEEE0C3.toInt(),
            textArgb = 0xFF33261B.toInt(),
            tipArgb = 0xFF826850.toInt(),
            menuBgArgb = 0xFFFAF3E4.toInt(),
            menuContainerArgb = 0xFFF0E2C8.toInt(),
            accentArgb = 0xFFA85426.toInt(),
            darkStatusIcon = true,
        ),
        nightPalette = ReadingSkinPalette(
            paperTopArgb = 0xFF1C1611.toInt(),
            paperBottomArgb = 0xFF140F0B.toInt(),
            textArgb = 0xFFD9CBB9.toInt(),
            tipArgb = 0xFF96836E.toInt(),
            menuBgArgb = 0xFF241C16.toInt(),
            menuContainerArgb = 0xFF30261E.toInt(),
            accentArgb = 0xFFE59B5E.toInt(),
            darkStatusIcon = false,
        ),
    )

    val all: List<ReadingSkin> = listOf(
        jadeBamboo,
        sakuraBreeze,
        inkMist,
        starlitFirefly,
        autumnMaple,
    )

    fun byId(id: String): ReadingSkin? = all.firstOrNull { it.id == id }
}
