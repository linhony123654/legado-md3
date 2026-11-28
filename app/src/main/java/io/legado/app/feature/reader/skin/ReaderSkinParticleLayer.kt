package io.legado.app.feature.reader.skin

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.domain.model.skin.ReadingSkinParticleDensity
import io.legado.app.domain.model.skin.ReadingSkinParticlePreset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private class SkinParticle(
    var x: Float = 0f,
    var y: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var size: Float = 8f,
    var rotation: Float = 0f,
    var spin: Float = 0f,
    var phase: Float = 0f,
    var alpha: Float = 0f,
    var maxAlpha: Float = 0.35f,
    var ageSec: Float = 0f,
    var lifeSec: Float = 5f,
    var active: Boolean = false,
)

/**
 * Low-power (~30fps), zero-recomposition Compose Canvas particle engine for animated reading skins.
 *
 * Key eye-care & battery design:
 * - Spawns preferentially in the upper-right chapter-header zone and outer page margins so particles
 *   avoid dense central body text.
 * - In chapter-start flourish mode (`flourishDurationSec > 0`), particles spawn only during the
 *   opening flourish window and then gently drift off-screen until the loop settles at 0% CPU.
 * - Automatically pauses when the Lifecycle leaves RESUMED or when `enabled == false`.
 */
@Composable
fun ReaderSkinParticleLayer(
    preset: ReadingSkinParticlePreset,
    density: ReadingSkinParticleDensity,
    isDark: Boolean,
    accentColor: Color,
    enabled: Boolean,
    /**
     * When > 0, limits active spawning to this many seconds after each [triggerKey] change
     * (Qidian-style chapter-opening flourish). When 0, loops gently while [enabled] is true.
     */
    flourishDurationSec: Int,
    /** Incremented or changed whenever a new chapter opens or user taps "Replay preview". */
    triggerKey: Any,
    /** Overall visibility fade (0..1), e.g. from scroll or page-turn fade-out. */
    visibilityAlpha: () -> Float,
    /** Restricts spawning strictly to the upper chapter-header band when true. */
    headerBandOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    if (preset == ReadingSkinParticlePreset.None) return

    val maxParticles = density.maxCount
    val particles = remember(preset, maxParticles) {
        Array(maxParticles) { SkinParticle() }
    }
    var frameTick by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(lifecycleOwner, preset, maxParticles, enabled, flourishDurationSec, triggerKey, headerBandOnly) {
        particles.forEach { it.active = false }
        frameTick += 1L
        if (!enabled) return@LaunchedEffect

        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val rng = Random(triggerKey.hashCode() xor preset.ordinal)
            var elapsedSec = 0f
            var lastFrameNs = 0L
            var spawnAccumulator = 0f
            val spawnInterval = when (density) {
                ReadingSkinParticleDensity.Low -> 0.55f
                ReadingSkinParticleDensity.Medium -> 0.34f
                ReadingSkinParticleDensity.High -> 0.22f
            }

            // Seed a small opening cluster immediately so entering a chapter feels alive on frame 1
            val initialBurst = minOf(maxParticles, if (headerBandOnly) 4 else 3)
            for (i in 0 until initialBurst) {
                spawnParticle(particles[i], preset, rng, headerBandOnly, preAged = true)
            }
            frameTick += 1L

            while (true) {
                val frameNs = withFrameNanos { it }
                if (lastFrameNs == 0L) {
                    lastFrameNs = frameNs
                    continue
                }
                val dtNs = frameNs - lastFrameNs
                // Cap updates at ~30fps for ultra-low reading power draw
                if (dtNs < 32_000_000L) continue
                lastFrameNs = frameNs
                val dt = (dtNs / 1_000_000_000f).coerceAtMost(0.08f)
                elapsedSec += dt

                val canSpawn = flourishDurationSec <= 0 || elapsedSec < flourishDurationSec.toFloat()
                if (canSpawn) {
                    spawnAccumulator += dt
                    if (spawnAccumulator >= spawnInterval) {
                        spawnAccumulator = 0f
                        particles.firstOrNull { !it.active }?.let { slot ->
                            spawnParticle(slot, preset, rng, headerBandOnly, preAged = false)
                        }
                    }
                }

                var anyAlive = false
                for (p in particles) {
                    if (!p.active) continue
                    p.ageSec += dt
                    if (p.ageSec >= p.lifeSec) {
                        p.active = false
                        continue
                    }
                    p.phase += dt * 1.9f
                    val swayX = sin(p.phase) * when (preset) {
                        ReadingSkinParticlePreset.BambooLeaves -> 0.018f
                        ReadingSkinParticlePreset.SakuraPetals -> 0.024f
                        ReadingSkinParticlePreset.Fireflies -> 0.012f
                        ReadingSkinParticlePreset.SoftRain -> 0.0f
                        ReadingSkinParticlePreset.GoldenMotes -> 0.009f
                        ReadingSkinParticlePreset.None -> 0f
                    }
                    p.x += (p.vx + swayX) * dt
                    p.y += p.vy * dt
                    p.rotation += p.spin * dt

                    val progress = (p.ageSec / p.lifeSec).coerceIn(0f, 1f)
                    val envelope = when {
                        progress < 0.18f -> progress / 0.18f
                        progress > 0.72f -> ((1f - progress) / 0.28f).coerceAtLeast(0f)
                        else -> 1f
                    }
                    val shimmer = if (
                        preset == ReadingSkinParticlePreset.Fireflies ||
                        preset == ReadingSkinParticlePreset.GoldenMotes
                    ) {
                        0.65f + 0.35f * sin(p.phase * 2.2f)
                    } else 1f
                    p.alpha = p.maxAlpha * envelope * shimmer

                    if (p.x < -0.15f || p.x > 1.15f || p.y < -0.15f || p.y > 1.15f) {
                        p.active = false
                    } else {
                        anyAlive = true
                    }
                }

                frameTick += 1L
                // Once chapter flourish window ends and all particles drift away, sleep at 0% CPU
                if (!canSpawn && !anyAlive) break
            }
        }
    }

    Canvas(modifier = modifier) {
        // Read tick strictly inside DrawScope to prevent composable recomposition
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val globalAlpha = visibilityAlpha().coerceIn(0f, 1f)
        if (globalAlpha <= 0.01f) return@Canvas

        for (p in particles) {
            if (!p.active) continue
            val a = (p.alpha * globalAlpha).coerceIn(0f, 0.75f)
            if (a <= 0.005f) continue
            val cx = p.x * size.width
            val cy = p.y * size.height
            drawParticleShape(preset, Offset(cx, cy), p.size, p.rotation, a, isDark, accentColor)
        }
    }
}

private fun spawnParticle(
    p: SkinParticle,
    preset: ReadingSkinParticlePreset,
    rng: Random,
    headerBandOnly: Boolean,
    preAged: Boolean,
) {
    // Bias spawn into upper-right chapter-header zone or outer margins so body text stays unobstructed
    val spawnX = if (headerBandOnly) {
        0.42f + rng.nextFloat() * 0.56f
    } else {
        if (rng.nextFloat() < 0.72f) {
            if (rng.nextBoolean()) 0.76f + rng.nextFloat() * 0.22f else 0.02f + rng.nextFloat() * 0.16f
        } else {
            0.18f + rng.nextFloat() * 0.64f
        }
    }

    p.active = true
    p.phase = rng.nextFloat() * (2f * PI.toFloat())
    p.rotation = rng.nextFloat() * 360f

    when (preset) {
        ReadingSkinParticlePreset.BambooLeaves -> {
            p.x = spawnX
            p.y = if (headerBandOnly) 0.02f + rng.nextFloat() * 0.12f else -0.04f + rng.nextFloat() * 0.18f
            p.vx = -0.022f - rng.nextFloat() * 0.018f
            p.vy = 0.045f + rng.nextFloat() * 0.032f
            p.size = 11f + rng.nextFloat() * 8f
            p.spin = -28f + rng.nextFloat() * 56f
            p.maxAlpha = 0.26f + rng.nextFloat() * 0.18f
            p.lifeSec = 4.2f + rng.nextFloat() * 2.4f
        }
        ReadingSkinParticlePreset.SakuraPetals -> {
            p.x = spawnX
            p.y = if (headerBandOnly) 0.01f + rng.nextFloat() * 0.12f else -0.04f + rng.nextFloat() * 0.20f
            p.vx = -0.030f - rng.nextFloat() * 0.022f
            p.vy = 0.042f + rng.nextFloat() * 0.030f
            p.size = 8f + rng.nextFloat() * 6f
            p.spin = -42f + rng.nextFloat() * 84f
            p.maxAlpha = 0.28f + rng.nextFloat() * 0.20f
            p.lifeSec = 4.4f + rng.nextFloat() * 2.6f
        }
        ReadingSkinParticlePreset.Fireflies -> {
            p.x = spawnX
            p.y = if (headerBandOnly) 0.14f + rng.nextFloat() * 0.22f else 0.28f + rng.nextFloat() * 0.65f
            p.vx = -0.008f + rng.nextFloat() * 0.016f
            p.vy = -0.018f - rng.nextFloat() * 0.022f
            p.size = 7f + rng.nextFloat() * 8f
            p.spin = 0f
            p.maxAlpha = 0.32f + rng.nextFloat() * 0.24f
            p.lifeSec = 4.0f + rng.nextFloat() * 3.0f
        }
        ReadingSkinParticlePreset.SoftRain -> {
            p.x = spawnX
            p.y = if (headerBandOnly) 0.0f + rng.nextFloat() * 0.08f else -0.05f + rng.nextFloat() * 0.20f
            p.vx = -0.032f
            p.vy = 0.19f + rng.nextFloat() * 0.10f
            p.size = 16f + rng.nextFloat() * 14f
            p.spin = 0f
            p.maxAlpha = 0.16f + rng.nextFloat() * 0.14f
            p.lifeSec = 1.6f + rng.nextFloat() * 1.1f
        }
        ReadingSkinParticlePreset.GoldenMotes -> {
            p.x = spawnX
            p.y = if (headerBandOnly) 0.04f + rng.nextFloat() * 0.24f else 0.08f + rng.nextFloat() * 0.80f
            p.vx = -0.010f + rng.nextFloat() * 0.018f
            p.vy = 0.012f + rng.nextFloat() * 0.018f
            p.size = 6f + rng.nextFloat() * 7f
            p.spin = 0f
            p.maxAlpha = 0.24f + rng.nextFloat() * 0.20f
            p.lifeSec = 4.8f + rng.nextFloat() * 2.8f
        }
        ReadingSkinParticlePreset.None -> {
            p.active = false
        }
    }
    p.ageSec = if (preAged) rng.nextFloat() * (p.lifeSec * 0.35f) else 0f
}

private fun DrawScope.drawParticleShape(
    preset: ReadingSkinParticlePreset,
    center: Offset,
    sizePx: Float,
    rotationDeg: Float,
    alpha: Float,
    isDark: Boolean,
    accent: Color,
) {
    when (preset) {
        ReadingSkinParticlePreset.BambooLeaves -> {
            val leafColor = if (isDark) Color(0xFF93E3AE) else Color(0xFF3E8458)
            rotate(rotationDeg, pivot = center) {
                val p = Path().apply {
                    moveTo(center.x - sizePx, center.y)
                    quadraticTo(center.x, center.y - sizePx * 0.42f, center.x + sizePx, center.y)
                    quadraticTo(center.x, center.y + sizePx * 0.34f, center.x - sizePx, center.y)
                    close()
                }
                drawPath(p, color = leafColor.copy(alpha = alpha))
            }
        }
        ReadingSkinParticlePreset.SakuraPetals -> {
            val petalColor = if (isDark) Color(0xFFFFB8CF) else Color(0xFFE0769A)
            rotate(rotationDeg, pivot = center) {
                val p = Path().apply {
                    moveTo(center.x, center.y + sizePx * 0.65f)
                    cubicTo(
                        center.x - sizePx * 0.8f, center.y + sizePx * 0.1f,
                        center.x - sizePx * 0.5f, center.y - sizePx * 0.8f,
                        center.x, center.y - sizePx * 0.45f,
                    )
                    cubicTo(
                        center.x + sizePx * 0.5f, center.y - sizePx * 0.8f,
                        center.x + sizePx * 0.8f, center.y + sizePx * 0.1f,
                        center.x, center.y + sizePx * 0.65f,
                    )
                    close()
                }
                drawPath(p, color = petalColor.copy(alpha = alpha))
            }
        }
        ReadingSkinParticlePreset.Fireflies -> {
            val glowColor = if (isDark) Color(0xFFFFE596) else accent
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowColor.copy(alpha = alpha), Color.Transparent),
                    center = center,
                    radius = sizePx * 1.4f,
                ),
                radius = sizePx * 1.4f,
                center = center,
            )
            drawCircle(
                color = Color.White.copy(alpha = (alpha * 1.1f).coerceAtMost(0.7f)),
                radius = sizePx * 0.28f,
                center = center,
            )
        }
        ReadingSkinParticlePreset.SoftRain -> {
            val rainColor = if (isDark) Color(0xFFAEC2D9) else Color(0xFF637487)
            val dx = -sizePx * 0.18f
            val dy = sizePx
            drawLine(
                color = rainColor.copy(alpha = alpha),
                start = center,
                end = Offset(center.x + dx, center.y + dy),
                strokeWidth = 1.6f,
                cap = StrokeCap.Round,
            )
        }
        ReadingSkinParticlePreset.GoldenMotes -> {
            val moteColor = if (isDark) Color(0xFFF7CE88) else Color(0xFFD69A42)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(moteColor.copy(alpha = alpha), Color.Transparent),
                    center = center,
                    radius = sizePx * 1.25f,
                ),
                radius = sizePx * 1.25f,
                center = center,
            )
        }
        ReadingSkinParticlePreset.None -> Unit
    }
}
