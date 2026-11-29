package io.legado.app.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Subtle Apple iOS 26 atmospheric ambient mesh backdrop behind Liquid Glass surfaces.
 *
 * Light mode renders a clean, airy cool-pearl canvas with delicate sky/lavender/warm accents
 * so floating glass capsules and cards have tonal depth to refract without muddying text.
 * Dark mode renders deep midnight obsidian with soft sapphire/indigo/violet edge glows so
 * 360-degree glass rim highlights stand out with crisp contrast.
 *
 * In power-save mode, drift animation stops cleanly and renders a static multi-radial wash.
 */
@Composable
fun LiquidGlassAmbientBackground(
    modifier: Modifier = Modifier,
) {
    val config = currentLiquidGlassConfig ?: return
    if (!config.ambientBackgroundEnabled) return

    val phase = if (config.ambientMotionEnabled) {
        val transition = rememberInfiniteTransition(label = "LiquidGlassAmbient")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 26_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ambientPhase",
        )
        animated
    } else {
        0.55f
    }

    val isDark = config.isDark
    val isPureBlack = config.isPureBlack
    val accent = config.accentColor
    val baseColor = LegadoTheme.colorScheme.background

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        drawRect(color = baseColor)

        val dx1 = cos(phase) * w * 0.06f
        val dy1 = sin(phase) * h * 0.04f
        val dx2 = sin(phase * 0.85f + 1.4f) * w * 0.07f
        val dy2 = cos(phase * 0.85f + 1.4f) * h * 0.05f
        val dx3 = cos(phase * 0.7f + 3.1f) * w * 0.05f
        val dy3 = sin(phase * 0.7f + 3.1f) * h * 0.04f

        if (isDark) {
            val strength = if (isPureBlack) 0.55f else 1f
            val topLeftOrb = accent.copy(alpha = 0.22f * strength)
            val midRightOrb = Color(0xFF5E5CE6).copy(alpha = 0.20f * strength)
            val bottomOrb = Color(0xFF30B0C7).copy(alpha = 0.16f * strength)

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(topLeftOrb, Color.Transparent),
                    center = Offset(w * 0.18f + dx1, h * 0.14f + dy1),
                    radius = w * 0.92f,
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(midRightOrb, Color.Transparent),
                    center = Offset(w * 0.86f + dx2, h * 0.44f + dy2),
                    radius = w * 0.88f,
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(bottomOrb, Color.Transparent),
                    center = Offset(w * 0.36f + dx3, h * 0.88f + dy3),
                    radius = w * 0.95f,
                )
            )
        } else {
            val topLeftOrb = accent.copy(alpha = 0.16f)
            val midRightOrb = Color(0xFFAF52DE).copy(alpha = 0.11f)
            val bottomOrb = Color(0xFF32ADE6).copy(alpha = 0.13f)
            val warmHighlight = Color(0xFFFFD6A5).copy(alpha = 0.12f)

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(topLeftOrb, Color.Transparent),
                    center = Offset(w * 0.16f + dx1, h * 0.12f + dy1),
                    radius = w * 0.95f,
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(midRightOrb, Color.Transparent),
                    center = Offset(w * 0.88f + dx2, h * 0.36f + dy2),
                    radius = w * 0.86f,
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(bottomOrb, Color.Transparent),
                    center = Offset(w * 0.72f + dx3, h * 0.86f + dy3),
                    radius = w * 0.92f,
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(warmHighlight, Color.Transparent),
                    center = Offset(w * 0.18f - dx3, h * 0.76f - dy2),
                    radius = w * 0.75f,
                )
            )
        }
    }
}
