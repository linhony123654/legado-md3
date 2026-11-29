package io.legado.app.ui.widget.components.liquidglass

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.capsule.ContinuousCapsule
import com.kyant.capsule.ContinuousRoundedRectangle
import io.legado.app.ui.theme.LiquidGlassConfig
import io.legado.app.ui.theme.LiquidGlassTier
import io.legado.app.ui.theme.currentLiquidGlassConfig

/** Canonical Apple continuous-curvature shapes & concentric radius helpers for [ComposeEngine.LiquidGlass]. */
object LiquidGlassShapes {
    val Capsule: Shape = ContinuousCapsule
    val SheetTop: Shape = ContinuousRoundedRectangle(28.dp, 28.dp, 0.dp, 0.dp)
    val Dialog: Shape = ContinuousRoundedRectangle(28.dp)
    val Menu: Shape = ContinuousRoundedRectangle(22.dp)

    val SheetOuterRadius: Dp = 28.dp
    val DialogOuterRadius: Dp = 28.dp
    val MenuOuterRadius: Dp = 22.dp

    fun card(cornerRadius: Dp = 20.dp): Shape = ContinuousRoundedRectangle(cornerRadius)

    /**
     * Computes a concentric continuous-curvature inner shape from an outer corner radius and
     * container inset (`innerRadius = (outerRadius - inset).coerceAtLeast(minRadius)`),
     * matching Apple iOS 26 nested-surface geometry.
     */
    fun concentric(
        outerRadius: Dp,
        inset: Dp,
        minRadius: Dp = 10.dp,
    ): Shape = ContinuousRoundedRectangle((outerRadius - inset).coerceAtLeast(minRadius))
}

/**
 * Unified reusable Apple HIG control-layer Liquid Glass surface composable.
 * Supports [LiquidGlassTier.Regular] (floating bars, search orb, popovers, reader menu)
 * and [LiquidGlassTier.Subtle] (top-bar orbs, category pill containers, secondary controls).
 */
@Composable
fun LiquidGlassSurface(
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    tier: LiquidGlassTier = LiquidGlassTier.Regular,
    shape: Shape = LiquidGlassShapes.card(22.dp),
    tintColor: Color? = null,
    emphasizedRim: Boolean = tier == LiquidGlassTier.Regular,
    shadowRadius: Dp = if (tier == LiquidGlassTier.Regular) 16.dp else 10.dp,
    innerShadowRadius: Dp = if (tier == LiquidGlassTier.Regular) 4.dp else 0.dp,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    role: Role? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = if (onClick != null) remember { MutableInteractionSource() } else null
    val clickModifier = if (onClick != null && interactionSource != null) {
        Modifier
            .liquidGlassSpringPress(
                interactionSource = interactionSource,
                pressedScale = 0.94f,
                enabled = enabled,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = role,
                onClick = onClick,
            )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(clickModifier)
            .liquidGlassBackdrop(
                backdrop = backdrop,
                shape = shape,
                tier = tier,
                tintColor = tintColor,
                emphasizedRim = emphasizedRim,
                shadowRadius = shadowRadius,
                innerShadowRadius = innerShadowRadius,
            ),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Reusable capsule-shaped Liquid Glass pill control for floating tabs, chips, and compact controls.
 */
@Composable
fun LiquidGlassPill(
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    tier: LiquidGlassTier = LiquidGlassTier.Subtle,
    tintColor: Color? = null,
    emphasizedRim: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    role: Role? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    LiquidGlassSurface(
        backdrop = backdrop,
        modifier = modifier,
        tier = tier,
        shape = LiquidGlassShapes.Capsule,
        tintColor = tintColor,
        emphasizedRim = emphasizedRim,
        onClick = onClick,
        enabled = enabled,
        role = role,
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Tier-1 optical Liquid Glass modifier for floating control-layer elements (bottom navigation
 * capsule, detached search orb, top-bar orbs, floating menus, reader control bar).
 *
 * - On Android 13+ (API 33+) with a live [backdrop]: performs real-time backdrop sampling with
 *   vibrancy, light center-preserving blur, concentrated 8-14dp outer-rim SDF lens refraction,
 *   depth magnification, optional outer-rim RGB chromatic dispersion (respecting power-save mode),
 *   45-degree directional AGSL highlight + single directional rim gradient, and soft shadow.
 * - On Android 8-12 (API < 33) or when [backdrop] is unavailable: degrades gracefully to a
 *   translucent frosted surface with the same 45-degree directional specular rim stroke.
 */
@Composable
fun Modifier.liquidGlassBackdrop(
    backdrop: Backdrop?,
    shape: Shape = ContinuousCapsule,
    tier: LiquidGlassTier = LiquidGlassTier.Subtle,
    tintColor: Color? = null,
    blurRadius: Dp? = null,
    lensHeight: Dp? = null,
    lensAmount: Dp? = null,
    depthEffect: Boolean = true,
    chromaticAberration: Boolean? = null,
    rimWidth: Dp = if (tier == LiquidGlassTier.Regular) 0.70.dp else 0.65.dp,
    emphasizedRim: Boolean = tier == LiquidGlassTier.Regular,
    shadowRadius: Dp = if (tier == LiquidGlassTier.Regular) 16.dp else 10.dp,
    innerShadowRadius: Dp = 0.dp,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
): Modifier {
    val config = currentLiquidGlassConfig ?: return this
    val isRegular = tier == LiquidGlassTier.Regular
    val resolvedTint = tintColor ?: if (isRegular) config.floatingSurfaceTint else config.controlSurfaceTint
    val resolvedBlur = blurRadius ?: if (isRegular) config.floatingBarBlurRadius else config.controlBlurRadius
    val resolvedLensHeight = lensHeight ?: if (isRegular) config.floatingBarLensHeight else config.controlLensHeight
    val resolvedLensAmount = lensAmount ?: if (isRegular) config.floatingBarLensAmount else config.controlLensAmount
    val resolvedDispersion = chromaticAberration ?: config.chromaticAberrationEnabled
    val rimBrush = config.floatingRimBrush(emphasized = emphasizedRim)
    val sheenBrush = config.floatingSheenBrush()

    if (backdrop != null && config.opticalSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return this
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    vibrancy()
                    if (resolvedBlur > 0.dp) {
                        blur(resolvedBlur.toPx())
                    }
                    if (config.lensEnabled && resolvedLensAmount > 0.dp && resolvedLensHeight > 0.dp) {
                        lens(
                            refractionHeight = resolvedLensHeight.toPx(),
                            refractionAmount = resolvedLensAmount.toPx(),
                            depthEffect = depthEffect,
                            chromaticAberration = resolvedDispersion,
                        )
                    }
                },
                highlight = {
                    Highlight(
                        width = 0.85.dp,
                        blurRadius = 0.6.dp,
                        alpha = if (config.isDark) {
                            if (emphasizedRim) 0.42f else 0.28f
                        } else {
                            if (emphasizedRim) 0.60f else 0.44f
                        },
                        style = HighlightStyle.Default(angle = 45f, falloff = 1.6f),
                    )
                },
                shadow = if (shadowRadius > 0.dp) {
                    {
                        Shadow(
                            radius = shadowRadius,
                            color = config.shadowColor,
                        )
                    }
                } else {
                    null
                },
                innerShadow = if (innerShadowRadius > 0.dp) {
                    {
                        InnerShadow(
                            radius = innerShadowRadius,
                            alpha = if (config.isDark) 0.18f else 0.10f,
                        )
                    }
                } else {
                    null
                },
                layerBlock = layerBlock,
                onDrawSurface = {
                    drawRect(resolvedTint)
                    drawRect(sheenBrush)
                },
            )
            .border(BorderStroke(rimWidth, rimBrush), shape)
    }

    // Graceful fallback for API < 33 or surfaces without a live backdrop.
    return this
        .then(
            if (layerBlock != null) Modifier.graphicsLayer(layerBlock) else Modifier
        )
        .then(
            if (shadowRadius > 0.dp) {
                Modifier.shadow(
                    elevation = (shadowRadius * 0.50f).coerceAtMost(10.dp),
                    shape = shape,
                    clip = false,
                    ambientColor = config.shadowColor,
                    spotColor = config.shadowColor,
                )
            } else {
                Modifier
            }
        )
        .clip(shape)
        .background(resolvedTint, shape)
        .background(sheenBrush, shape)
        .border(BorderStroke(rimWidth, rimBrush), shape)
}

/**
 * Restrained content-layer card surface for scrollable dashboard cards and grouped containers
 * (Home, Explore, My). Strictly avoids offscreen GPU refraction and uses whisper-thin 45-degree
 * directional borders ([LiquidGlassConfig.cardRimBrush]) so floating glass controls separate
 * cleanly in visual hierarchy without glass-on-glass clutter.
 */
@Composable
fun Modifier.liquidGlassCard(
    shape: Shape = LiquidGlassShapes.card(),
    tintColor: Color? = null,
    border: BorderStroke? = null,
    elevation: Dp = 4.dp,
    emphasizedRim: Boolean = false,
): Modifier {
    val config = currentLiquidGlassConfig ?: return this
    val resolvedTint = tintColor ?: config.cardSurfaceTint
    val resolvedBorder = border ?: BorderStroke(
        width = if (emphasizedRim) 0.70.dp else 0.55.dp,
        brush = if (emphasizedRim) config.floatingRimBrush(false) else config.cardRimBrush(),
    )
    val sheenBrush = config.cardSheenBrush()

    return this
        .then(
            if (elevation > 0.dp) {
                Modifier.shadow(
                    elevation = elevation,
                    shape = shape,
                    clip = false,
                    ambientColor = config.shadowColor,
                    spotColor = config.shadowColor,
                )
            } else {
                Modifier
            }
        )
        .clip(shape)
        .background(resolvedTint, shape)
        .drawWithContent {
            drawRect(sheenBrush)
            drawContent()
        }
        .border(resolvedBorder, shape)
}

/**
 * Spring physics press deformation for Liquid Glass interactive buttons, pills, and cards.
 */
fun Modifier.liquidGlassSpringPress(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.95f,
    enabled: Boolean = true,
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.56f,
            stiffness = 460f,
            visibilityThreshold = 0.001f,
        ),
        label = "liquidGlassSpringPress",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Computes adaptive container tint for a content-layer card while preserving caller-specified
 * accent or semantic surface hues (e.g. expanded source cards or tinted banners).
 */
internal fun resolveLiquidGlassCardTint(
    config: LiquidGlassConfig,
    explicitContainerColor: Color?,
    opacityFactor: Float,
): Color {
    val base = explicitContainerColor ?: config.cardSurfaceTint
    if (explicitContainerColor == null) {
        return base.copy(alpha = (base.alpha * opacityFactor).coerceIn(0f, 1f))
    }
    if (explicitContainerColor == Color.Transparent) return Color.Transparent
    val targetAlpha = if (config.isDark) 0.70f else 0.76f
    return base.copy(alpha = (base.alpha.coerceAtMost(targetAlpha) * opacityFactor).coerceIn(0f, 1f))
}

/**
 * Synchronizes dialog/sheet window system bar icon contrast (white icons in Dark Liquid Glass)
 * and applies native Android 12+ window background blur behind floating sheets and dialogs.
 */
@Composable
fun ApplyLiquidGlassDialogWindowEffects(
    isDark: Boolean,
    blurBehindRadiusPx: Int = 26,
) {
    val view = LocalView.current
    val config = currentLiquidGlassConfig
    val effectiveBlur = if (config?.powerSaveMode == true) 0 else blurBehindRadiusPx
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        val isLightBar = !isDark
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLightBar
            isAppearanceLightNavigationBars = isLightBar
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && effectiveBlur > 0) {
            runCatching {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = effectiveBlur
                }
            }
        }
    }
}
