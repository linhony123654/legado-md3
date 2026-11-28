package io.legado.app.feature.reader.skin

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import io.legado.app.domain.model.skin.ReadingSkinArtPlacement
import io.legado.app.domain.model.skin.ReadingSkinVectorMotif
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Resolution-independent procedural editorial illustrations for the 5 built-in reading skins.
 * Drawn strictly at low-contrast watermark intensity so chapter titles and text stay crisp.
 */
fun DrawScope.drawBuiltInSkinArtwork(
    motif: ReadingSkinVectorMotif,
    placement: ReadingSkinArtPlacement,
    isDark: Boolean,
    alpha: Float,
    swayPhase: Float = 0f,
    accentColor: Color,
    anchorTopPx: Float = 0f,
) {
    if (alpha <= 0.005f || size.width <= 1f || size.height <= 1f) return
    val clampedAlpha = alpha.coerceIn(0f, 0.85f)

    val boxWidth: Float
    val boxHeight: Float
    val originX: Float
    val originY: Float

    when (placement) {
        ReadingSkinArtPlacement.TopRight -> {
            boxWidth = size.width * 0.62f
            boxHeight = (size.height * 0.34f).coerceAtLeast(boxWidth * 0.78f)
            originX = size.width - boxWidth
            originY = anchorTopPx.coerceAtLeast(0f)
        }
        ReadingSkinArtPlacement.BottomRight -> {
            boxWidth = size.width * 0.60f
            boxHeight = (size.height * 0.32f).coerceAtLeast(boxWidth * 0.75f)
            originX = size.width - boxWidth
            originY = (size.height - boxHeight).coerceAtLeast(0f)
        }
        ReadingSkinArtPlacement.FullScreen -> {
            boxWidth = size.width * 0.82f
            boxHeight = size.height * 0.52f
            originX = size.width - boxWidth
            originY = anchorTopPx.coerceAtLeast(0f)
        }
    }

    withTransform({
        translate(left = originX, top = originY)
    }) {
        val region = Size(boxWidth, boxHeight)
        when (motif) {
            ReadingSkinVectorMotif.JadeBamboo ->
                drawJadeBambooMotif(region, isDark, clampedAlpha, swayPhase, accentColor)
            ReadingSkinVectorMotif.SakuraBreeze ->
                drawSakuraBreezeMotif(region, isDark, clampedAlpha, swayPhase, accentColor)
            ReadingSkinVectorMotif.InkMist ->
                drawInkMistMotif(region, isDark, clampedAlpha, swayPhase, accentColor)
            ReadingSkinVectorMotif.StarlitFirefly ->
                drawStarlitFireflyMotif(region, isDark, clampedAlpha, swayPhase, accentColor)
            ReadingSkinVectorMotif.AutumnMaple ->
                drawAutumnMapleMotif(region, isDark, clampedAlpha, swayPhase, accentColor)
        }
    }
}

private fun DrawScope.drawJadeBambooMotif(
    region: Size,
    isDark: Boolean,
    alpha: Float,
    swayPhase: Float,
    accent: Color,
) {
    val w = region.width
    val h = region.height
    val sway = sin(swayPhase) * 2.2f

    // Soft jade-mist radial halo behind the bamboo motif
    val haloColor = if (isDark) accent.copy(alpha = alpha * 0.24f) else accent.copy(alpha = alpha * 0.16f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(haloColor, Color.Transparent),
            center = Offset(w * 0.78f, h * 0.26f),
            radius = w * 0.62f,
        ),
        radius = w * 0.62f,
        center = Offset(w * 0.78f, h * 0.26f),
    )

    // Distant ink-wash hill curve at the lower half of the chapter-header corner
    val hillColor = if (isDark) Color(0xFF5FA67A) else Color(0xFF4F8762)
    val hillPath = Path().apply {
        moveTo(w * 0.12f, h * 0.78f)
        cubicTo(w * 0.38f, h * 0.56f, w * 0.66f, h * 0.62f, w * 1.04f, h * 0.44f)
        lineTo(w * 1.04f, h * 0.86f)
        lineTo(w * 0.12f, h * 0.86f)
        close()
    }
    drawPath(
        path = hillPath,
        brush = Brush.verticalGradient(
            colors = listOf(hillColor.copy(alpha = alpha * 0.22f), Color.Transparent),
            startY = h * 0.42f,
            endY = h * 0.86f,
        ),
    )

    // Two slender ink-wash bamboo stalks rising along the right edge
    val stalkPrimary = if (isDark) Color(0xFF7FD19C).copy(alpha = alpha * 0.48f) else Color(0xFF2F6B46).copy(alpha = alpha * 0.44f)
    val stalkSecondary = if (isDark) Color(0xFF69B585).copy(alpha = alpha * 0.30f) else Color(0xFF47835C).copy(alpha = alpha * 0.28f)

    fun drawStalk(startX: Float, topY: Float, bottomY: Float, tilt: Float, strokeW: Float, color: Color) {
        val segments = 4
        val segH = (bottomY - topY) / segments
        for (i in 0 until segments) {
            val y0 = topY + i * segH
            val y1 = y0 + segH - 4f
            val x0 = startX + tilt * (i.toFloat() / segments) + sway * (1f - i * 0.2f)
            val x1 = startX + tilt * ((i + 1f) / segments) + sway * (1f - (i + 1f) * 0.2f)
            drawLine(
                color = color,
                start = Offset(x0, y0),
                end = Offset(x1, y1),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
            // Bamboo node ring
            drawLine(
                color = color.copy(alpha = (color.alpha * 1.35f).coerceAtMost(0.8f)),
                start = Offset(x1 - strokeW * 1.25f, y1 + 1.5f),
                end = Offset(x1 + strokeW * 1.25f, y1 + 1.5f),
                strokeWidth = strokeW * 0.55f,
                cap = StrokeCap.Round,
            )
        }
    }

    drawStalk(w * 0.82f, -h * 0.04f, h * 0.82f, -w * 0.06f, 5.2f, stalkPrimary)
    drawStalk(w * 0.67f, h * 0.04f, h * 0.68f, w * 0.05f, 3.6f, stalkSecondary)

    // Delicate bamboo twig & lance-shaped leaves gently swaying
    val leafColor = if (isDark) Color(0xFF8BE0AA) else Color(0xFF34734C)
    fun drawBambooLeaf(pivot: Offset, angleDeg: Float, length: Float, width: Float, leafAlpha: Float) {
        rotate(degrees = angleDeg + sway * 1.4f, pivot = pivot) {
            val p = Path().apply {
                moveTo(pivot.x, pivot.y)
                quadraticTo(
                    pivot.x - length * 0.45f,
                    pivot.y - width,
                    pivot.x - length,
                    pivot.y,
                )
                quadraticTo(
                    pivot.x - length * 0.45f,
                    pivot.y + width * 0.72f,
                    pivot.x,
                    pivot.y,
                )
                close()
            }
            drawPath(p, color = leafColor.copy(alpha = alpha * leafAlpha))
        }
    }

    // Upper cluster
    val c1 = Offset(w * 0.79f + sway * 0.6f, h * 0.22f)
    drawBambooLeaf(c1, -18f, w * 0.30f, 11f, 0.52f)
    drawBambooLeaf(c1, 8f, w * 0.34f, 12f, 0.44f)
    drawBambooLeaf(c1, 34f, w * 0.24f, 9f, 0.36f)
    drawBambooLeaf(c1, -42f, w * 0.22f, 8.5f, 0.34f)

    // Mid cluster reaching softly toward chapter header
    val c2 = Offset(w * 0.68f + sway * 0.5f, h * 0.39f)
    drawBambooLeaf(c2, -8f, w * 0.28f, 10f, 0.40f)
    drawBambooLeaf(c2, 22f, w * 0.31f, 10.5f, 0.34f)
    drawBambooLeaf(c2, 48f, w * 0.20f, 8f, 0.26f)

    // Lower airy spray
    val c3 = Offset(w * 0.85f + sway * 0.3f, h * 0.54f)
    drawBambooLeaf(c3, -24f, w * 0.24f, 9f, 0.32f)
    drawBambooLeaf(c3, 12f, w * 0.26f, 9.5f, 0.28f)

    // Subtle vermilion traditional seal mark accent
    val sealColor = if (isDark) Color(0xFFE07A6E).copy(alpha = alpha * 0.42f) else Color(0xFFB84339).copy(alpha = alpha * 0.36f)
    drawRect(
        color = sealColor,
        topLeft = Offset(w * 0.88f, h * 0.70f),
        size = Size(12f, 18f),
        style = Stroke(width = 1.6f),
    )
}

private fun DrawScope.drawSakuraBreezeMotif(
    region: Size,
    isDark: Boolean,
    alpha: Float,
    swayPhase: Float,
    accent: Color,
) {
    val w = region.width
    val h = region.height
    val sway = sin(swayPhase) * 2.4f

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = alpha * 0.18f), Color.Transparent),
            center = Offset(w * 0.72f, h * 0.24f),
            radius = w * 0.58f,
        ),
        radius = w * 0.58f,
        center = Offset(w * 0.72f, h * 0.24f),
    )

    val branchColor = if (isDark) Color(0xFFA87D8B).copy(alpha = alpha * 0.45f) else Color(0xFF7D5462).copy(alpha = alpha * 0.40f)
    val mainBranch = Path().apply {
        moveTo(w * 1.04f, h * 0.06f)
        cubicTo(w * 0.72f, h * 0.14f + sway, w * 0.48f, h * 0.28f - sway * 0.5f, w * 0.18f, h * 0.34f + sway)
    }
    drawPath(mainBranch, color = branchColor, style = Stroke(width = 4.2f, cap = StrokeCap.Round))

    val subBranch = Path().apply {
        moveTo(w * 0.68f, h * 0.18f + sway * 0.6f)
        quadraticTo(w * 0.54f, h * 0.36f, w * 0.44f, h * 0.50f + sway * 0.8f)
    }
    drawPath(subBranch, color = branchColor.copy(alpha = branchColor.alpha * 0.78f), style = Stroke(width = 2.6f, cap = StrokeCap.Round))

    val petalPrimary = if (isDark) Color(0xFFF3A7BE) else Color(0xFFD96D90)
    val petalLight = if (isDark) Color(0xFFFFD1DF) else Color(0xFFF2A5BE)

    fun drawBlossom(center: Offset, radius: Float, blossomAlpha: Float) {
        val shifted = Offset(center.x + sway * 0.5f, center.y + sway * 0.4f)
        for (i in 0 until 5) {
            val angle = i * 72f + sway * 1.8f
            rotate(angle, pivot = shifted) {
                val p = Path().apply {
                    moveTo(shifted.x, shifted.y)
                    cubicTo(
                        shifted.x - radius * 0.55f, shifted.y - radius * 0.45f,
                        shifted.x - radius * 0.35f, shifted.y - radius * 1.05f,
                        shifted.x, shifted.y - radius * 0.88f,
                    )
                    cubicTo(
                        shifted.x + radius * 0.35f, shifted.y - radius * 1.05f,
                        shifted.x + radius * 0.55f, shifted.y - radius * 0.45f,
                        shifted.x, shifted.y,
                    )
                    close()
                }
                drawPath(p, color = petalPrimary.copy(alpha = alpha * blossomAlpha))
            }
        }
        drawCircle(
            color = petalLight.copy(alpha = alpha * blossomAlpha * 0.9f),
            radius = radius * 0.22f,
            center = shifted,
        )
    }

    drawBlossom(Offset(w * 0.78f, h * 0.14f), w * 0.095f, 0.55f)
    drawBlossom(Offset(w * 0.56f, h * 0.24f), w * 0.085f, 0.48f)
    drawBlossom(Offset(w * 0.34f, h * 0.32f), w * 0.068f, 0.40f)
    drawBlossom(Offset(w * 0.47f, h * 0.46f), w * 0.072f, 0.38f)
    drawBlossom(Offset(w * 0.88f, h * 0.28f), w * 0.062f, 0.35f)
}

private fun DrawScope.drawInkMistMotif(
    region: Size,
    isDark: Boolean,
    alpha: Float,
    swayPhase: Float,
    accent: Color,
) {
    val w = region.width
    val h = region.height
    val drift = sin(swayPhase) * 6f
    val inkMain = if (isDark) Color(0xFFB3BDC9) else Color(0xFF3E4652)
    val inkSoft = if (isDark) Color(0xFF8896A8) else Color(0xFF6B7482)

    // Soft ink moon / sun halo
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = alpha * 0.20f), Color.Transparent),
            center = Offset(w * 0.76f, h * 0.22f),
            radius = w * 0.38f,
        ),
        radius = w * 0.38f,
        center = Offset(w * 0.76f, h * 0.22f),
    )

    // Layered distant mountains
    val backPeak = Path().apply {
        moveTo(w * 0.06f, h * 0.68f)
        cubicTo(w * 0.32f, h * 0.30f, w * 0.52f, h * 0.24f, w * 0.76f, h * 0.52f)
        cubicTo(w * 0.88f, h * 0.34f, w * 0.98f, h * 0.32f, w * 1.05f, h * 0.42f)
        lineTo(w * 1.05f, h * 0.78f)
        lineTo(w * 0.06f, h * 0.78f)
        close()
    }
    drawPath(
        path = backPeak,
        brush = Brush.verticalGradient(
            colors = listOf(inkSoft.copy(alpha = alpha * 0.34f), Color.Transparent),
            startY = h * 0.22f,
            endY = h * 0.78f,
        ),
    )

    val frontPeak = Path().apply {
        moveTo(w * 0.24f, h * 0.82f)
        cubicTo(w * 0.48f, h * 0.54f, w * 0.72f, h * 0.42f, w * 1.05f, h * 0.58f)
        lineTo(w * 1.05f, h * 0.88f)
        lineTo(w * 0.24f, h * 0.88f)
        close()
    }
    drawPath(
        path = frontPeak,
        brush = Brush.verticalGradient(
            colors = listOf(inkMain.copy(alpha = alpha * 0.38f), Color.Transparent),
            startY = h * 0.44f,
            endY = h * 0.88f,
        ),
    )

    // Flowing ink-mist ribbon clouds drifting gently
    for (band in 0..1) {
        val y = h * (0.48f + band * 0.16f)
        val cloud = Path().apply {
            moveTo(w * 0.14f + drift * (band + 1) * 0.5f, y)
            quadraticTo(w * 0.45f + drift, y - 14f, w * 0.74f + drift * 0.6f, y + 4f)
            quadraticTo(w * 0.90f, y + 12f, w * 1.02f, y - 2f)
        }
        drawPath(
            path = cloud,
            color = inkMain.copy(alpha = alpha * (0.20f - band * 0.05f)),
            style = Stroke(width = 7f - band * 2f, cap = StrokeCap.Round),
        )
    }
}

private fun DrawScope.drawStarlitFireflyMotif(
    region: Size,
    isDark: Boolean,
    alpha: Float,
    swayPhase: Float,
    accent: Color,
) {
    val w = region.width
    val h = region.height
    val pulse = 0.85f + 0.15f * sin(swayPhase * 1.5f)
    val starColor = if (isDark) Color(0xFF9EC7FF) else Color(0xFF3E6BB0)
    val warmGold = if (isDark) Color(0xFFFFE08A) else Color(0xFFD69838)

    // Nebula glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = alpha * 0.28f * pulse), Color.Transparent),
            center = Offset(w * 0.72f, h * 0.28f),
            radius = w * 0.56f,
        ),
        radius = w * 0.56f,
        center = Offset(w * 0.72f, h * 0.28f),
    )

    // Delicate orbital rings
    drawCircle(
        color = starColor.copy(alpha = alpha * 0.24f),
        radius = w * 0.34f,
        center = Offset(w * 0.78f, h * 0.26f),
        style = Stroke(width = 1.4f),
    )
    drawCircle(
        color = starColor.copy(alpha = alpha * 0.15f),
        radius = w * 0.48f,
        center = Offset(w * 0.78f, h * 0.26f),
        style = Stroke(width = 1.0f),
    )

    // Crescent moon via subtle layered arc
    val moonCenter = Offset(w * 0.75f, h * 0.25f)
    val moonR = w * 0.13f
    val crescent = Path().apply {
        moveTo(moonCenter.x + moonR * 0.3f, moonCenter.y - moonR)
        cubicTo(
            moonCenter.x - moonR * 0.85f, moonCenter.y - moonR * 0.75f,
            moonCenter.x - moonR * 0.85f, moonCenter.y + moonR * 0.75f,
            moonCenter.x + moonR * 0.3f, moonCenter.y + moonR,
        )
        cubicTo(
            moonCenter.x - moonR * 0.32f, moonCenter.y + moonR * 0.58f,
            moonCenter.x - moonR * 0.32f, moonCenter.y - moonR * 0.58f,
            moonCenter.x + moonR * 0.3f, moonCenter.y - moonR,
        )
        close()
    }
    drawPath(crescent, color = warmGold.copy(alpha = alpha * 0.62f * pulse))

    // Four-point star sparkles
    fun drawStar(c: Offset, r: Float, color: Color, starAlpha: Float) {
        val p = Path().apply {
            moveTo(c.x, c.y - r)
            quadraticTo(c.x, c.y, c.x + r, c.y)
            quadraticTo(c.x, c.y, c.x, c.y + r)
            quadraticTo(c.x, c.y, c.x - r, c.y)
            quadraticTo(c.x, c.y, c.x, c.y - r)
            close()
        }
        drawPath(p, color = color.copy(alpha = alpha * starAlpha * pulse))
    }

    drawStar(Offset(w * 0.44f, h * 0.18f), 11f, starColor, 0.58f)
    drawStar(Offset(w * 0.56f, h * 0.42f), 8.5f, warmGold, 0.54f)
    drawStar(Offset(w * 0.86f, h * 0.48f), 7f, starColor, 0.45f)
    drawStar(Offset(w * 0.32f, h * 0.34f), 6f, warmGold, 0.40f)
}

private fun DrawScope.drawAutumnMapleMotif(
    region: Size,
    isDark: Boolean,
    alpha: Float,
    swayPhase: Float,
    accent: Color,
) {
    val w = region.width
    val h = region.height
    val sway = sin(swayPhase) * 2.0f

    // Warm autumn sunset halo
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = alpha * 0.20f), Color.Transparent),
            center = Offset(w * 0.74f, h * 0.26f),
            radius = w * 0.58f,
        ),
        radius = w * 0.58f,
        center = Offset(w * 0.74f, h * 0.26f),
    )

    val branchColor = if (isDark) Color(0xFFB58967).copy(alpha = alpha * 0.42f) else Color(0xFF7D5333).copy(alpha = alpha * 0.38f)
    val branch = Path().apply {
        moveTo(w * 1.04f, h * 0.10f)
        cubicTo(w * 0.74f, h * 0.16f + sway, w * 0.52f, h * 0.30f, w * 0.24f, h * 0.28f + sway)
    }
    drawPath(branch, color = branchColor, style = Stroke(width = 3.8f, cap = StrokeCap.Round))

    val mapleRed = if (isDark) Color(0xFFEB8E60) else Color(0xFFC25128)
    val mapleGold = if (isDark) Color(0xFFF0BE73) else Color(0xFFD68D36)

    fun drawMapleLeaf(center: Offset, r: Float, rotDeg: Float, color: Color, leafAlpha: Float) {
        val shifted = Offset(center.x + sway * 0.6f, center.y + sway * 0.4f)
        rotate(rotDeg + sway * 1.6f, pivot = shifted) {
            val path = Path()
            val lobes = 5
            for (i in 0 until lobes) {
                val angle = (-130.0 + i * 65.0) * PI / 180.0
                val lobeLen = if (i == 2) r * 1.15f else if (i == 1 || i == 3) r * 0.92f else r * 0.65f
                val tipX = shifted.x + (cos(angle) * lobeLen).toFloat()
                val tipY = shifted.y + (sin(angle) * lobeLen).toFloat()
                val midAngle = angle + 32.0 * PI / 180.0
                val notchX = shifted.x + (cos(midAngle) * r * 0.36f).toFloat()
                val notchY = shifted.y + (sin(midAngle) * r * 0.36f).toFloat()
                if (i == 0) path.moveTo(shifted.x, shifted.y + r * 0.3f)
                path.lineTo(tipX, tipY)
                if (i < lobes - 1) path.lineTo(notchX, notchY)
            }
            path.close()
            drawPath(path, color = color.copy(alpha = alpha * leafAlpha))
        }
    }

    drawMapleLeaf(Offset(w * 0.76f, h * 0.18f), w * 0.11f, -15f, mapleRed, 0.50f)
    drawMapleLeaf(Offset(w * 0.52f, h * 0.28f), w * 0.095f, 18f, mapleGold, 0.45f)
    drawMapleLeaf(Offset(w * 0.32f, h * 0.27f), w * 0.075f, -28f, mapleRed, 0.38f)
    drawMapleLeaf(Offset(w * 0.66f, h * 0.44f), w * 0.082f, 34f, mapleRed, 0.34f)
    drawMapleLeaf(Offset(w * 0.86f, h * 0.36f), w * 0.072f, -8f, mapleGold, 0.36f)
}
