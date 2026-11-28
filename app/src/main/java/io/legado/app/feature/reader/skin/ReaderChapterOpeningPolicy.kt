package io.legado.app.feature.reader.skin

import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinTriggerMode
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.transition.ReaderTransitionMode

data class ReaderChapterOpeningAnchor(
    val chapterIndex: Int = -1,
    val pageIndex: Int = -1,
    val isChapterStart: Boolean = false,
    val contentTopPx: Float = 0f,
    val titleBottomPx: Float = 0f,
    val pageHeightPx: Float = 0f,
)

/**
 * Pure geometry and transition policies for non-intrusive chapter-opening skins.
 */
object ReaderChapterOpeningPolicy {

    fun resolveAnchor(page: ReaderPage?): ReaderChapterOpeningAnchor {
        if (page == null || page.isPlaceholder) {
            return ReaderChapterOpeningAnchor()
        }
        val isChapterStart = page.id.pageIndex == 0
        val titleElements = if (isChapterStart) {
            page.elements.filterIsInstance<ReaderElement.Text>().filter { it.emphasized }
        } else {
            emptyList()
        }
        val fallbackTitleBottom = page.contentTopPx + page.heightPx * 0.18f
        val titleBottom = titleElements
            .maxOfOrNull { it.bounds.bottom }
            ?.coerceIn(page.contentTopPx + 24f, page.heightPx * 0.42f)
            ?: fallbackTitleBottom

        return ReaderChapterOpeningAnchor(
            chapterIndex = page.id.chapterIndex,
            pageIndex = page.id.pageIndex,
            isChapterStart = isChapterStart,
            contentTopPx = page.contentTopPx,
            titleBottomPx = titleBottom,
            pageHeightPx = page.heightPx.toFloat(),
        )
    }

    /**
     * In continuous scroll mode, smoothly fades chapter-opening artwork from 1 -> 0 as the user
     * scrolls down past the upper 38% of the viewport on chapter page 1.
     */
    fun resolveScrollOpeningAlpha(
        window: ReaderPageWindow,
        scrollOffsetY: Float,
        viewportHeightPx: Float,
    ): Float {
        val current = window.current ?: return 0f
        if (current.isPlaceholder) return 0f
        if (current.id.pageIndex == 0) {
            val fadeDistance = (viewportHeightPx * 0.38f).coerceAtLeast(180f)
            // scrollOffsetY is 0 at top of page and becomes negative as the user scrolls down.
            val scrolledDownPx = (-scrollOffsetY).coerceAtLeast(0f)
            return (1f - scrolledDownPx / fadeDistance).coerceIn(0f, 1f)
        }
        // If the next page in the scroll stream is the start of a new chapter sliding up into view,
        // wait until it becomes current so the bloom feels anchored to the new chapter header.
        return 0f
    }

    /**
     * Decides whether paged text canvases can skip their per-page opaque background so a unified
     * animated backdrop stays continuous across page turns without restarting GIF/MP4 animations.
     *
     * Overlapping transitions (Cover, Parallax, Simulation, Curls, Ripples) MUST keep opaque page
     * backgrounds so underlying text never ghosts through the page being lifted.
     */
    fun shouldUseTransparentPageBackground(
        skin: ReadingSkin?,
        transitionMode: ReaderTransitionMode,
        isEInkMode: Boolean,
    ): Boolean {
        if (skin == null || isEInkMode) return false
        val supportsTransparentPages = when (transitionMode) {
            ReaderTransitionMode.SCROLL,
            ReaderTransitionMode.SLIDE,
            ReaderTransitionMode.FADE,
            ReaderTransitionMode.NONE,
            -> true
            else -> false
        }
        if (!supportsTransparentPages) return false
        return skin.applyPaperPalette ||
            (skin.triggerMode == ReadingSkinTriggerMode.AlwaysAmbient &&
                skin.mediaKind != ReadingSkinMediaKind.None)
    }
}
