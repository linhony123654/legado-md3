package io.legado.app.ui.widget.components.topbar

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import io.legado.app.ui.animation.InteractiveHighlight
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalTopBarBackdrop
import io.legado.app.ui.theme.currentLiquidGlassConfig
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

@Composable
internal fun Modifier.topBarLiquidGlass(shape: Shape): Modifier {
    val isLiquidGlassEngine = LegadoTheme.composeEngine == ComposeEngine.LiquidGlass
    val liquidConfig = currentLiquidGlassConfig
    val backdrop = LocalTopBarBackdrop.current
    if (isLiquidGlassEngine && (backdrop == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)) {
        val config = liquidConfig ?: return this
        return this
            .shadow(
                elevation = 6.dp,
                shape = shape,
                clip = false,
                ambientColor = config.shadowColor,
                spotColor = config.shadowColor,
            )
            .clip(shape)
            .background(config.controlSurfaceTint, shape)
            .background(config.floatingSheenBrush(), shape)
            .border(BorderStroke(0.65.dp, config.floatingRimBrush(emphasized = false)), shape)
    }
    if (backdrop == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val containerColor = if (isLiquidGlassEngine && liquidConfig != null) {
        liquidConfig.controlSurfaceTint
    } else {
        LegadoTheme.colorScheme.surface.copy(alpha = 0.5f)
    }
    val shadowColor = if (isLiquidGlassEngine && liquidConfig != null) {
        liquidConfig.shadowColor
    } else {
        Color.Black.copy(alpha = 0.04f)
    }
    val blurRadiusDp = if (isLiquidGlassEngine && liquidConfig != null) liquidConfig.controlBlurRadius else 12.dp
    val lensHeightDp = if (isLiquidGlassEngine && liquidConfig != null) liquidConfig.controlLensHeight else 24.dp
    val lensAmountDp = if (isLiquidGlassEngine && liquidConfig != null) liquidConfig.controlLensAmount else 24.dp
    val enableChromaticAberration = isLiquidGlassEngine && liquidConfig?.chromaticAberrationEnabled == true
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight = remember(animationScope) { InteractiveHighlight(animationScope) }
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadiusDp.toPx())
            if (!isLiquidGlassEngine || liquidConfig?.lensEnabled == true) {
                lens(
                    refractionHeight = lensHeightDp.toPx(),
                    refractionAmount = lensAmountDp.toPx(),
                    depthEffect = isLiquidGlassEngine,
                    chromaticAberration = enableChromaticAberration,
                )
            }
        },
        highlight = {
            if (isLiquidGlassEngine && liquidConfig != null) {
                Highlight(
                    width = 0.8.dp,
                    blurRadius = 0.55.dp,
                    alpha = if (liquidConfig.isDark) 0.34f else 0.52f,
                    style = HighlightStyle.Default(angle = 45f, falloff = 1.6f),
                )
            } else {
                Highlight.Default
            }
        },
        shadow = {
            Shadow(
                radius = 12.dp,
                color = shadowColor
            )
        },
        layerBlock = {
            val width = size.width
            val height = size.height
            if (width > 0f && height > 0f) {
                val progress = interactiveHighlight.pressProgress
                val scale = 1f + 4.dp.toPx() / height * progress
                val maxOffset = size.minDimension
                val dragOffset = interactiveHighlight.dragOffset
                translationX = maxOffset * tanh(0.05f * dragOffset.x / maxOffset) * progress
                translationY = maxOffset * tanh(0.05f * dragOffset.y / maxOffset) * progress
                val maxDragScale = 4.dp.toPx() / height
                val offsetAngle = atan2(dragOffset.y, dragOffset.x)
                scaleX = scale + maxDragScale *
                        abs(cos(offsetAngle) * dragOffset.x / size.maxDimension) *
                        (width / height).coerceAtMost(1f) * progress
                scaleY = scale + maxDragScale *
                        abs(sin(offsetAngle) * dragOffset.y / size.maxDimension) *
                        (height / width).coerceAtMost(1f) * progress
            }
        },
        onDrawSurface = {
            drawRect(containerColor)
            if (isLiquidGlassEngine && liquidConfig != null) {
                drawRect(liquidConfig.floatingSheenBrush())
            }
        },
    )
        .then(
            if (isLiquidGlassEngine && liquidConfig != null) {
                Modifier.border(
                    BorderStroke(0.65.dp, liquidConfig.floatingRimBrush(emphasized = false)),
                    shape,
                )
            } else {
                Modifier
            }
        )
        .then(interactiveHighlight.modifier)
        .then(interactiveHighlight.gestureModifier)
}

@Composable
internal fun topBarLiquidGlassEnabled(): Boolean =
    LegadoTheme.composeEngine == ComposeEngine.LiquidGlass ||
        (LocalTopBarBackdrop.current != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
