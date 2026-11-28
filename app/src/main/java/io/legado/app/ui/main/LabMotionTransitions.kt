package io.legado.app.ui.main

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.metadata
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import io.legado.app.core.ui.morph.BookCoverMorphAnchors
import io.legado.app.domain.model.settings.LabAnimationSpeed
import io.legado.app.domain.model.settings.LabBookTransitionStyle
import io.legado.app.domain.model.settings.LabPageTransitionStyle
import io.legado.app.domain.model.settings.LabSettings
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

val LocalLabMotionSettings = staticCompositionLocalOf { LabSettings() }

private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

internal fun computeBookTransitionMetadata(
    predictiveBackEnabled: Boolean,
    labSettings: LabSettings,
    isBookInfo: Boolean,
): Map<String, Any> {
    val style = labSettings.effectiveBookTransitionStyle
    val speed = labSettings.effectiveAnimationSpeed
    if (style == LabBookTransitionStyle.Default) {
        val ms = if (isBookInfo) 300 else 600
        return metadata {
            put(NavDisplay.TransitionKey) {
                fadeIn(animationSpec = tween(ms)) togetherWith fadeOut(animationSpec = tween(ms))
            }
            put(NavDisplay.PopTransitionKey) {
                fadeIn(animationSpec = tween(ms)) togetherWith fadeOut(animationSpec = tween(ms))
            }
            if (predictiveBackEnabled) {
                put(NavDisplay.PredictivePopTransitionKey) { _ ->
                    fadeIn(animationSpec = tween(ms)) togetherWith fadeOut(animationSpec = tween(ms))
                }
            }
        }
    }

    val openMs = speed.scaleMillis(if (isBookInfo) 420 else 560)
    val closeMs = speed.scaleMillis(if (isBookInfo) 360 else 500)
    val fadeFastMs = speed.scaleMillis(200)

    val enterSpec: ContentTransform = when (style) {
        LabBookTransitionStyle.Default -> fadeIn(tween(openMs)) togetherWith fadeOut(tween(openMs))
        LabBookTransitionStyle.BookFlip3D -> {
            (scaleIn(
                animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                initialScale = 0.92f,
                transformOrigin = TransformOrigin(0f, 0.5f),
            ) + fadeIn(tween(fadeFastMs))) togetherWith
                (scaleOut(
                    animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                    targetScale = 0.92f,
                ) + fadeOut(tween(openMs)))
        }
        LabBookTransitionStyle.SpringZoom -> {
            (scaleIn(
                animationSpec = spring(
                    dampingRatio = 0.78f,
                    stiffness = speed.scaleStiffness(260f),
                ),
                initialScale = 0.84f,
            ) + fadeIn(tween(fadeFastMs))) togetherWith
                (scaleOut(
                    animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                    targetScale = 0.92f,
                ) + fadeOut(tween(openMs)))
        }
        LabBookTransitionStyle.CircularReveal -> {
            fadeIn(tween(speed.scaleMillis(120))) togetherWith
                (scaleOut(
                    animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                    targetScale = 0.96f,
                ) + fadeOut(tween(openMs)))
        }
        LabBookTransitionStyle.SilkParallax -> {
            (slideInVertically(
                animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                initialOffsetY = { (it * 0.14f).roundToInt() },
            ) + scaleIn(
                animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                initialScale = 0.91f,
                transformOrigin = TransformOrigin(0.5f, 0.85f),
            ) + fadeIn(tween(fadeFastMs))) togetherWith
                (scaleOut(
                    animationSpec = tween(openMs, easing = EmphasizedDecelerate),
                    targetScale = 0.93f,
                ) + fadeOut(tween(openMs)))
        }
    }

    fun exitSpec(predictive: Boolean): ContentTransform {
        val easing = if (predictive) LinearEasing else EmphasizedAccelerate
        val dur = if (predictive) speed.scaleMillis(360) else closeMs
        return when (style) {
            LabBookTransitionStyle.Default -> fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
            LabBookTransitionStyle.BookFlip3D -> {
                (scaleIn(
                    animationSpec = tween(dur, easing = easing),
                    initialScale = 0.92f,
                ) + fadeIn(tween(dur))) togetherWith
                    (scaleOut(
                        animationSpec = tween(dur, easing = easing),
                        targetScale = 0.90f,
                        transformOrigin = TransformOrigin(0f, 0.5f),
                    ) + fadeOut(tween(dur)))
            }
            LabBookTransitionStyle.SpringZoom -> {
                (scaleIn(
                    animationSpec = tween(dur, easing = easing),
                    initialScale = 0.92f,
                ) + fadeIn(tween(dur))) togetherWith
                    (scaleOut(
                        animationSpec = tween(dur, easing = easing),
                        targetScale = 0.84f,
                    ) + fadeOut(tween(dur)))
            }
            LabBookTransitionStyle.CircularReveal -> {
                val fadeDelay = (dur * 0.55f).roundToInt()
                val fadeDur = (dur - fadeDelay).coerceAtLeast(60)
                (scaleIn(
                    animationSpec = tween(dur, easing = easing),
                    initialScale = 0.96f,
                ) + fadeIn(tween(dur))) togetherWith
                    fadeOut(tween(durationMillis = fadeDur, delayMillis = fadeDelay))
            }
            LabBookTransitionStyle.SilkParallax -> {
                (scaleIn(
                    animationSpec = tween(dur, easing = easing),
                    initialScale = 0.93f,
                ) + fadeIn(tween(dur))) togetherWith
                    (slideOutVertically(
                        animationSpec = tween(dur, easing = easing),
                        targetOffsetY = { (it * 0.14f).roundToInt() },
                    ) + scaleOut(
                        animationSpec = tween(dur, easing = easing),
                        targetScale = 0.91f,
                        transformOrigin = TransformOrigin(0.5f, 0.85f),
                    ) + fadeOut(tween(dur)))
            }
        }
    }

    return metadata {
        put(NavDisplay.TransitionKey) { enterSpec }
        put(NavDisplay.PopTransitionKey) { exitSpec(predictive = false) }
        if (predictiveBackEnabled) {
            put(NavDisplay.PredictivePopTransitionKey) { _ -> exitSpec(predictive = true) }
        }
    }
}

internal fun readerSharedBoundsSpringFor(labSettings: LabSettings): FiniteAnimationSpec<Rect> {
    val speed = labSettings.effectiveAnimationSpeed
    return when (labSettings.effectiveBookTransitionStyle) {
        LabBookTransitionStyle.Default -> spring(dampingRatio = 1f, stiffness = 260f)
        LabBookTransitionStyle.BookFlip3D -> spring(
            dampingRatio = 0.82f,
            stiffness = speed.scaleStiffness(240f),
        )
        LabBookTransitionStyle.SpringZoom -> spring(
            dampingRatio = 0.74f,
            stiffness = speed.scaleStiffness(280f),
        )
        LabBookTransitionStyle.CircularReveal -> spring(
            dampingRatio = 0.92f,
            stiffness = speed.scaleStiffness(300f),
        )
        LabBookTransitionStyle.SilkParallax -> spring(
            dampingRatio = 0.86f,
            stiffness = speed.scaleStiffness(250f),
        )
    }
}

/**
 * Draw-phase GPU modifier for fancy Lab book open/close animations.
 * Reads transition progress strictly inside graphicsLayer/drawWithContent so the reader
 * subtree never recomposes per frame.
 */
@Composable
internal fun Modifier.labBookSurfaceMotion(
    animatedVisibilityScope: AnimatedVisibilityScope?,
    sharedCoverKey: String?,
    labSettings: LabSettings,
): Modifier {
    val style = labSettings.effectiveBookTransitionStyle
    if (style == LabBookTransitionStyle.Default || animatedVisibilityScope == null) {
        return this
    }
    val speed = labSettings.effectiveAnimationSpeed
    val dur = speed.scaleMillis(520)
    val openProgress = animatedVisibilityScope.transition.animateFloat(
        transitionSpec = {
            when (style) {
                LabBookTransitionStyle.SpringZoom -> spring(
                    dampingRatio = 0.78f,
                    stiffness = speed.scaleStiffness(250f),
                )
                else -> tween(durationMillis = dur, easing = EmphasizedDecelerate)
            }
        },
        label = "lab-book-surface-progress",
    ) { state ->
        if (state == EnterExitState.Visible) 1f else 0f
    }

    val anchorCenter = remember(sharedCoverKey) {
        BookCoverMorphAnchors.get(sharedCoverKey)?.bounds?.center
    }

    return when (style) {
        LabBookTransitionStyle.Default -> this
        LabBookTransitionStyle.BookFlip3D -> this
            .graphicsLayer {
                val p = openProgress.value.coerceIn(0f, 1f)
                val closed = 1f - p
                if (closed > 0.001f) {
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    cameraDistance = 14f * density
                    rotationY = -28f * closed
                    shadowElevation = 24.dp.toPx() * sin(p * Math.PI).toFloat().coerceAtLeast(0f)
                }
            }
            .drawWithContent {
                drawContent()
                val p = openProgress.value.coerceIn(0f, 1f)
                val arc = sin(p * Math.PI).toFloat().coerceIn(0f, 1f)
                if (arc > 0.005f) {
                    val spineWidth = (size.width * 0.16f).coerceAtMost(72.dp.toPx())
                    // Spine fold crease shadow on left edge
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.34f * arc),
                                Color.Black.copy(alpha = 0.10f * arc),
                                Color.Transparent,
                            ),
                            startX = 0f,
                            endX = spineWidth,
                        ),
                        size = Size(spineWidth, size.height),
                    )
                    // Specular light sheen sweeping across opening page
                    val sheenX = size.width * p
                    val sheenW = size.width * 0.28f
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.14f * arc),
                                Color.Transparent,
                            ),
                            startX = sheenX - sheenW / 2f,
                            endX = sheenX + sheenW / 2f,
                        ),
                    )
                }
            }

        LabBookTransitionStyle.SpringZoom -> this
            .graphicsLayer {
                val p = openProgress.value.coerceIn(0f, 1.08f)
                val closed = (1f - p).coerceAtLeast(0f)
                if (closed > 0.001f) {
                    shadowElevation = 20.dp.toPx() * closed
                }
            }

        LabBookTransitionStyle.CircularReveal -> {
            val revealShape = remember(openProgress, anchorCenter) {
                CircularRevealShape(
                    progress = { openProgress.value },
                    origin = anchorCenter,
                )
            }
            this
                .graphicsLayer {
                    val p = openProgress.value
                    if (p < 0.998f) {
                        shape = revealShape
                        clip = true
                    }
                }
                .drawWithContent {
                    drawContent()
                    val p = openProgress.value.coerceIn(0f, 1f)
                    if (p in 0.02f..0.98f) {
                        val center = anchorCenter?.let {
                            Offset(
                                x = it.x.coerceIn(0f, size.width),
                                y = it.y.coerceIn(0f, size.height),
                            )
                        } ?: Offset(size.width / 2f, size.height / 2f)
                        val maxR = maxRevealRadius(size, center)
                        val r = maxR * p
                        val ringAlpha = sin(p * Math.PI).toFloat().coerceIn(0f, 1f) * 0.38f
                        drawCircle(
                            color = Color.White.copy(alpha = ringAlpha),
                            radius = r,
                            center = center,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                }
        }

        LabBookTransitionStyle.SilkParallax -> this
            .graphicsLayer {
                val p = openProgress.value.coerceIn(0f, 1f)
                val closed = 1f - p
                if (closed > 0.001f) {
                    transformOrigin = TransformOrigin(0.5f, 0.85f)
                    cameraDistance = 16f * density
                    rotationX = 9f * closed
                    shadowElevation = 22.dp.toPx() * closed
                }
            }
    }
}

internal fun maxRevealRadius(size: Size, origin: Offset): Float {
    val dx = max(origin.x, size.width - origin.x)
    val dy = max(origin.y, size.height - origin.y)
    return hypot(dx, dy)
}

internal class CircularRevealShape(
    private val progress: () -> Float,
    private val origin: Offset?,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val p = progress().coerceIn(0f, 1f)
        val center = origin?.let {
            Offset(
                x = it.x.coerceIn(0f, size.width),
                y = it.y.coerceIn(0f, size.height),
            )
        } ?: Offset(size.width / 2f, size.height / 2f)
        val radius = (maxRevealRadius(size, center) * p).coerceAtLeast(1f)
        val path = Path().apply {
            addOval(Rect(center = center, radius = radius))
        }
        return Outline.Generic(path)
    }
}

internal fun AnimatedContentTransitionScope<Scene<NavKey>>.labPageNavigationPreset(
    labSettings: LabSettings,
    forward: Boolean,
    layoutDirection: LayoutDirection,
    swipeEdge: Int? = null,
): ContentTransform? {
    val style = labSettings.effectivePageTransitionStyle
    if (style == LabPageTransitionStyle.FollowTheme) return null
    if (initialState !is NavigationPageScene || targetState !is NavigationPageScene) return null
    val speed = labSettings.effectiveAnimationSpeed
    val direction = if (layoutDirection == LayoutDirection.Rtl) -1 else 1
    val predictive = swipeEdge != null
    val dur = speed.scaleMillis(if (predictive) 300 else 380)
    val easing = if (predictive) LinearEasing else EmphasizedDecelerate

    return when (style) {
        LabPageTransitionStyle.FollowTheme -> null
        LabPageTransitionStyle.Depth3D -> {
            val slideMotion = if (predictive) {
                tween<IntOffset>(dur, easing = LinearEasing)
            } else {
                tween(dur, easing = EmphasizedDecelerate)
            }
            if (forward) {
                (slideInHorizontally(slideMotion) { direction * it } +
                    fadeIn(tween(speed.scaleMillis(180)))) togetherWith
                    (slideOutHorizontally(slideMotion) { (-direction * it * 0.22f).roundToInt() } +
                        scaleOut(tween(dur, easing = easing), targetScale = 0.91f) +
                        fadeOut(tween(dur)))
            } else {
                (slideInHorizontally(slideMotion) { (-direction * it * 0.22f).roundToInt() } +
                    scaleIn(tween(dur, easing = easing), initialScale = 0.91f) +
                    fadeIn(tween(dur))) togetherWith
                    (slideOutHorizontally(slideMotion) { direction * it } +
                        fadeOut(tween(dur)))
            }
        }
        LabPageTransitionStyle.FluidSpring -> {
            val springOffset = if (predictive) {
                tween<IntOffset>(dur, easing = LinearEasing)
            } else {
                spring(
                    dampingRatio = 0.80f,
                    stiffness = speed.scaleStiffness(340f),
                    visibilityThreshold = IntOffset(1, 1),
                )
            }
            val springFloat = if (predictive) {
                tween<Float>(dur, easing = LinearEasing)
            } else {
                spring(
                    dampingRatio = 0.80f,
                    stiffness = speed.scaleStiffness(340f),
                )
            }
            if (forward) {
                (slideInHorizontally(springOffset) { (direction * it * 0.45f).roundToInt() } +
                    scaleIn(springFloat, initialScale = 0.92f) +
                    fadeIn(tween(speed.scaleMillis(160)))) togetherWith
                    (scaleOut(springFloat, targetScale = 0.94f) + fadeOut(tween(dur)))
            } else {
                (scaleIn(springFloat, initialScale = 0.94f) + fadeIn(tween(dur))) togetherWith
                    (slideOutHorizontally(springOffset) { (direction * it * 0.45f).roundToInt() } +
                        scaleOut(springFloat, targetScale = 0.90f) +
                        fadeOut(tween(dur)))
            }
        }
        LabPageTransitionStyle.FloatSheet -> {
            val slideY = if (predictive) {
                tween<IntOffset>(dur, easing = LinearEasing)
            } else {
                tween(dur, easing = EmphasizedDecelerate)
            }
            if (forward) {
                (slideInVertically(slideY) { (it * 0.16f).roundToInt() } +
                    scaleIn(tween(dur, easing = easing), initialScale = 0.93f) +
                    fadeIn(tween(speed.scaleMillis(180)))) togetherWith
                    (scaleOut(tween(dur, easing = easing), targetScale = 0.94f) +
                        fadeOut(tween(dur)))
            } else {
                (scaleIn(tween(dur, easing = easing), initialScale = 0.94f) +
                    fadeIn(tween(dur))) togetherWith
                    (slideOutVertically(slideY) { (it * 0.16f).roundToInt() } +
                        scaleOut(tween(dur, easing = easing), targetScale = 0.92f) +
                        fadeOut(tween(dur)))
            }
        }
    }
}

@Composable
internal fun Modifier.labPageSurfaceDecoration(labSettings: LabSettings): Modifier {
    val style = labSettings.effectivePageTransitionStyle
    if (style != LabPageTransitionStyle.Depth3D) return this
    val speed = labSettings.effectiveAnimationSpeed
    val transition = LocalNavAnimatedContentScope.current.transition
    val progress = transition.animateFloat(
        transitionSpec = { tween(speed.scaleMillis(360), easing = FastOutSlowInEasing) },
        label = "lab-page-depth3d",
    ) { state ->
        when (state) {
            EnterExitState.PreEnter -> 1f
            EnterExitState.Visible -> 0f
            EnterExitState.PostExit -> -1f
        }
    }
    return graphicsLayer {
        val v = progress.value
        if (v > 0.005f || v < -0.005f) {
            cameraDistance = 16f * density
            rotationY = if (v > 0f) 11f * v else -6f * (-v)
            transformOrigin = if (v > 0f) TransformOrigin(0.15f, 0.5f) else TransformOrigin(0.85f, 0.5f)
        }
    }
}

/**
 * Tactile spring press-scale feedback for bookshelf cards when enabled in Lab.
 */
@Composable
fun Modifier.labPressBounce(
    interactionSource: InteractionSource,
    enabled: Boolean = LocalLabMotionSettings.current.effectiveBookshelfCardMotion,
): Modifier {
    if (!enabled) return this
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "lab-bookshelf-press-bounce",
    )
    return graphicsLayer {
        val s = scale.value
        scaleX = s
        scaleY = s
    }
}
