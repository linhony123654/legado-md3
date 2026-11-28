package io.legado.app.domain.model.skin

import io.legado.app.data.repository.SkinPaletteExtractor
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.model.ReaderRect
import io.legado.app.feature.reader.core.model.ReaderTextStyle
import io.legado.app.feature.reader.core.transition.ReaderTransitionMode
import io.legado.app.feature.reader.skin.ReaderChapterOpeningPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingSkinModelTest {

    @Test
    fun builtInSkinsHaveUniqueIdsSafeDefaultsAndHighContrast() {
        val skins = BuiltInReadingSkins.all
        assertEquals(5, skins.size)
        assertEquals(skins.size, skins.map { it.id }.toSet().size)

        skins.forEach { skin ->
            assertTrue(skin.isBuiltIn)
            assertEquals(ReadingSkinTriggerMode.ChapterStartOnly, skin.triggerMode)
            assertTrue(skin.safeArtOpacity in ReadingSkin.MIN_ART_OPACITY..ReadingSkin.MAX_ART_OPACITY)
            assertTrue(
                "Day text contrast for ${skin.id} should be >= 7:1",
                SkinPaletteExtractor.contrastRatio(skin.dayPalette.textArgb, skin.dayPalette.paperTopArgb) >= 7.0,
            )
            assertTrue(
                "Night text contrast for ${skin.id} should be >= 7:1",
                SkinPaletteExtractor.contrastRatio(skin.nightPalette.textArgb, skin.nightPalette.paperTopArgb) >= 7.0,
            )
        }
    }

    @Test
    fun effectiveSkinDisablesCompletelyInEInkMode() {
        val settings = ReadingSkinSettings(
            activeSkinId = BuiltInReadingSkins.ID_JADE_BAMBOO,
            skins = BuiltInReadingSkins.all,
        )
        assertNotNull(settings.effectiveFor(isEInkMode = false))
        assertNull(settings.effectiveFor(isEInkMode = true))
    }

    @Test
    fun derivedPalettesMaintainEyeCareContrastForExtremeSeedColors() {
        val extremeSeeds = listOf(
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
            0xFFFF0000.toInt(),
            0xFF00FF44.toInt(),
            0xFF1A3AFF.toInt(),
            0xFFFFEE00.toInt(),
        )
        extremeSeeds.forEach { seed ->
            val derived = SkinPaletteExtractor.derivePalettesFromSeedArgb(seed)
            assertTrue(
                "Day contrast must stay readable for seed ${Integer.toHexString(seed)}",
                SkinPaletteExtractor.contrastRatio(derived.dayPalette.textArgb, derived.dayPalette.paperTopArgb) >= 7.0,
            )
            assertTrue(
                "Night contrast must stay readable for seed ${Integer.toHexString(seed)}",
                SkinPaletteExtractor.contrastRatio(derived.nightPalette.textArgb, derived.nightPalette.paperTopArgb) >= 7.0,
            )
            assertTrue(derived.dayPalette.darkStatusIcon)
            assertFalse(derived.nightPalette.darkStatusIcon)
        }
    }

    @Test
    fun chapterOpeningAnchorDetectsFirstPageAndTitleBottom() {
        val titleElement = ReaderElement.Text(
            bounds = ReaderRect(40f, 120f, 600f, 210f),
            baselinePx = 195f,
            value = "第一章 初遇",
            style = ReaderTextStyle(colorArgb = 0xFF000000.toInt(), fontSizePx = 64f),
            selected = false,
            emphasized = true,
            chapterPosition = 0,
        )
        val firstPage = ReaderPage(
            id = ReaderPageId(chapterIndex = 3, pageIndex = 0),
            chapterTitle = "第一章 初遇",
            text = "第一章 初遇",
            widthPx = 1080,
            heightPx = 2200,
            contentTopPx = 100f,
            contentBottomPx = 2050f,
            elements = listOf(titleElement),
            revision = 1L,
        )
        val secondPage = firstPage.copy(id = ReaderPageId(chapterIndex = 3, pageIndex = 1), elements = emptyList())
        val placeholderPage = firstPage.copy(isPlaceholder = true)

        val anchor1 = ReaderChapterOpeningPolicy.resolveAnchor(firstPage)
        assertTrue(anchor1.isChapterStart)
        assertEquals(3, anchor1.chapterIndex)
        assertEquals(210f, anchor1.titleBottomPx, 0.1f)

        val anchor2 = ReaderChapterOpeningPolicy.resolveAnchor(secondPage)
        assertFalse(anchor2.isChapterStart)

        val anchorPlaceholder = ReaderChapterOpeningPolicy.resolveAnchor(placeholderPage)
        assertFalse(anchorPlaceholder.isChapterStart)
    }

    @Test
    fun scrollChapterOpeningAlphaFadesSmoothlyAsUserScrollsDown() {
        val page1 = ReaderPage(
            id = ReaderPageId(chapterIndex = 0, pageIndex = 0),
            chapterTitle = "序章",
            text = "序章",
            widthPx = 1080,
            heightPx = 2000,
            contentTopPx = 80f,
            contentBottomPx = 1900f,
            elements = emptyList(),
            revision = 1L,
        )
        val window = ReaderPageWindow(current = page1)
        val atTop = ReaderChapterOpeningPolicy.resolveScrollOpeningAlpha(window, 0f, 2000f)
        val midScroll = ReaderChapterOpeningPolicy.resolveScrollOpeningAlpha(window, -380f, 2000f)
        val pastHeader = ReaderChapterOpeningPolicy.resolveScrollOpeningAlpha(window, -900f, 2000f)

        assertEquals(1f, atTop, 0.001f)
        assertTrue(midScroll in 0.40f..0.60f)
        assertEquals(0f, pastHeader, 0.001f)

        val page2Window = ReaderPageWindow(current = page1.copy(id = ReaderPageId(0, 1)))
        assertEquals(0f, ReaderChapterOpeningPolicy.resolveScrollOpeningAlpha(page2Window, 0f, 2000f), 0.001f)
    }

    @Test
    fun transparentPageBackgroundPolicyProtectsOverlappingPageTurns() {
        val skin = BuiltInReadingSkins.jadeBamboo
        assertTrue(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.SCROLL, isEInkMode = false
            )
        )
        assertTrue(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.SLIDE, isEInkMode = false
            )
        )
        assertTrue(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.FADE, isEInkMode = false
            )
        )
        assertFalse(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.COVER, isEInkMode = false
            )
        )
        assertFalse(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.SIMULATION, isEInkMode = false
            )
        )
        assertFalse(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.IOS_CURL, isEInkMode = false
            )
        )
        assertFalse(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                skin, ReaderTransitionMode.SLIDE, isEInkMode = true
            )
        )
        // Keeping user's original background image (applyPaperPalette = false) must never skip drawing it
        val keepOriginalBgSkin = skin.copy(
            applyPaperPalette = false,
            triggerMode = ReadingSkinTriggerMode.AlwaysAmbient,
        )
        assertFalse(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                keepOriginalBgSkin, ReaderTransitionMode.SCROLL, isEInkMode = false
            )
        )
        assertFalse(
            ReaderChapterOpeningPolicy.shouldUseTransparentPageBackground(
                keepOriginalBgSkin, ReaderTransitionMode.SLIDE, isEInkMode = false
            )
        )
    }
}
