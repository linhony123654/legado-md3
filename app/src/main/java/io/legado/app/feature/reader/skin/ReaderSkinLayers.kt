package io.legado.app.feature.reader.skin

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.legado.app.domain.model.skin.ReadingSkin
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinSettings
import io.legado.app.domain.model.skin.ReadingSkinTriggerMode
import java.io.File
import kotlin.math.PI

val LocalReadingSkinSettings = staticCompositionLocalOf { ReadingSkinSettings() }

/**
 * Multi-stop soft paper gradient backdrop used when an animated reading skin applies its paper palette.
 */
@Composable
fun ReaderSkinPaperBackdrop(
    skin: ReadingSkin,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = skin.paletteFor(isDark)
    val topColor = Color(palette.paperTopArgb)
    val bottomColor = Color(palette.paperBottomArgb)
    val accentGlow = Color(palette.accentArgb).copy(alpha = if (isDark) 0.07f else 0.05f)

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(topColor, bottomColor),
            ),
        )
        // Subtle editorial warm vignette glow in the upper-right chapter corner
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accentGlow, Color.Transparent),
                center = Offset(size.width * 0.85f, size.height * 0.14f),
                radius = size.width * 0.72f,
            ),
            radius = size.width * 0.72f,
            center = Offset(size.width * 0.85f, size.height * 0.14f),
        )
    }
}

/**
 * Non-blocking atmospheric artwork + particle overlay driven by the active [ReadingSkin]
 * and the current chapter-opening state.
 *
 * Touch input passes straight through (no pointerInput modifiers), and all animation values are
 * read strictly inside DrawScope / graphicsLayer so the reader never recomposes per frame.
 */
@Composable
fun ReaderSkinAtmosphericOverlay(
    skin: ReadingSkin,
    isDark: Boolean,
    isEInkMode: Boolean,
    resolveMediaFile: (ReadingSkin, Boolean) -> File?,
    openingAnchor: ReaderChapterOpeningAnchor,
    scrollOpeningAlphaState: State<Float>?,
    isScrollMode: Boolean,
    replayToken: Int,
    modifier: Modifier = Modifier,
) {
    if (isEInkMode) return

    val palette = skin.paletteFor(isDark)
    val accentColor = Color(palette.accentArgb)

    val pagedHeroTarget = when (skin.triggerMode) {
        ReadingSkinTriggerMode.AlwaysAmbient -> 1f
        ReadingSkinTriggerMode.ChapterStartOnly,
        ReadingSkinTriggerMode.ChapterStartHeroAmbient,
        -> if (openingAnchor.isChapterStart) 1f else 0f
    }

    val pagedHeroVisibilityState = animateFloatAsState(
        targetValue = pagedHeroTarget,
        animationSpec = tween(
            durationMillis = if (pagedHeroTarget > 0.5f) 620 else 320,
            easing = FastOutSlowInEasing,
        ),
        label = "reading-skin-hero-visibility",
    )

    fun currentHeroVisibility(): Float = when {
        skin.triggerMode == ReadingSkinTriggerMode.AlwaysAmbient -> 1f
        isScrollMode && scrollOpeningAlphaState != null -> scrollOpeningAlphaState.value.coerceIn(0f, 1f)
        else -> pagedHeroVisibilityState.value.coerceIn(0f, 1f)
    }

    val heroActive by remember(skin.triggerMode, isScrollMode, scrollOpeningAlphaState, openingAnchor.isChapterStart) {
        derivedStateOf {
            when (skin.triggerMode) {
                ReadingSkinTriggerMode.AlwaysAmbient -> true
                ReadingSkinTriggerMode.ChapterStartOnly,
                ReadingSkinTriggerMode.ChapterStartHeroAmbient,
                -> if (isScrollMode && scrollOpeningAlphaState != null) {
                    scrollOpeningAlphaState.value > 0.05f
                } else {
                    openingAnchor.isChapterStart
                }
            }
        }
    }

    // Subtle breathing sway while artwork is visible
    val swayTransition = rememberInfiniteTransition(label = "reading-skin-sway")
    val swayPhaseState = swayTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "reading-skin-sway-phase",
    )

    val particlesEnabled = when (skin.triggerMode) {
        ReadingSkinTriggerMode.AlwaysAmbient -> true
        ReadingSkinTriggerMode.ChapterStartHeroAmbient -> true
        ReadingSkinTriggerMode.ChapterStartOnly -> heroActive
    }
    val particleFlourishSec = when (skin.triggerMode) {
        ReadingSkinTriggerMode.ChapterStartOnly -> skin.safeFlourishSeconds
        ReadingSkinTriggerMode.ChapterStartHeroAmbient,
        ReadingSkinTriggerMode.AlwaysAmbient,
        -> 0
    }
    val particleTriggerKey = when (skin.triggerMode) {
        ReadingSkinTriggerMode.ChapterStartOnly -> "${skin.id}:${openingAnchor.chapterIndex}:$replayToken"
        else -> "${skin.id}:$replayToken"
    }
    val particleHeaderBandOnly = skin.triggerMode == ReadingSkinTriggerMode.ChapterStartOnly

    val mediaFile = if (
        skin.mediaKind == ReadingSkinMediaKind.StaticImage ||
        skin.mediaKind == ReadingSkinMediaKind.AnimatedImage ||
        skin.mediaKind == ReadingSkinMediaKind.LoopVideo
    ) {
        resolveMediaFile(skin, isDark)
    } else null

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Hero Artwork Layer (built-in procedural vector OR custom static/GIF/WebP/MP4)
        when {
            mediaFile != null -> {
                ReaderSkinCustomMediaLayer(
                    mediaFile = mediaFile,
                    mediaKind = skin.mediaKind,
                    placement = skin.artPlacement,
                    alphaProvider = { currentHeroVisibility() * skin.safeArtOpacity },
                    shouldPlay = heroActive,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val v = currentHeroVisibility()
                            translationY = (1f - v) * 14.dp.toPx()
                        },
                )
            }
            skin.mediaKind == ReadingSkinMediaKind.BuiltInVector -> {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val v = currentHeroVisibility()
                            translationY = (1f - v) * 10.dp.toPx()
                            val s = 0.96f + 0.04f * v
                            scaleX = s
                            scaleY = s
                        },
                ) {
                    val vis = currentHeroVisibility()
                    if (vis > 0.005f) {
                        drawBuiltInSkinArtwork(
                            motif = skin.vectorMotif,
                            placement = skin.artPlacement,
                            isDark = isDark,
                            alpha = vis * skin.safeArtOpacity,
                            swayPhase = swayPhaseState.value,
                            accentColor = accentColor,
                            anchorTopPx = openingAnchor.contentTopPx * 0.45f,
                        )
                    }
                }
            }
            else -> Unit
        }

        // 2. Gentle Non-Intrusive Particle Layer
        ReaderSkinParticleLayer(
            preset = skin.particlePreset,
            density = skin.particleDensity,
            isDark = isDark,
            accentColor = accentColor,
            enabled = particlesEnabled,
            flourishDurationSec = particleFlourishSec,
            triggerKey = particleTriggerKey,
            visibilityAlpha = {
                when (skin.triggerMode) {
                    ReadingSkinTriggerMode.ChapterStartOnly -> currentHeroVisibility()
                    ReadingSkinTriggerMode.ChapterStartHeroAmbient -> 0.55f + 0.45f * currentHeroVisibility()
                    ReadingSkinTriggerMode.AlwaysAmbient -> 1f
                }
            },
            headerBandOnly = particleHeaderBandOnly,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
