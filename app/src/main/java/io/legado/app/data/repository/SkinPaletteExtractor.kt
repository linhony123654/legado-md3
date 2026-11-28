package io.legado.app.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import coil3.ImageLoader
import io.legado.app.domain.model.skin.ExtractedSkinPalettes
import io.legado.app.domain.model.skin.ReadingSkinPalette
import io.legado.app.ui.theme.extractSeedColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Extracts a harmonious seed color from static images, GIF/WebP animations, or MP4/WebM
 * first frames, and derives high-contrast eye-care Day & Night reading/menu palettes.
 */
object SkinPaletteExtractor {

    suspend fun extractFromUri(
        context: Context,
        imageLoader: ImageLoader,
        uri: Uri,
        isVideo: Boolean,
    ): ExtractedSkinPalettes? {
        val data: Any = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            java.io.File(uri.path!!)
        } else {
            uri
        }
        val seedArgb = if (isVideo) {
            extractVideoFirstFrameSeed(context, uri)
        } else {
            imageLoader.extractSeedColor(context = context, data = data)?.toArgb()
        } ?: return null
        return derivePalettesFromSeedArgb(seedArgb)
    }

    private suspend fun extractVideoFirstFrameSeed(context: Context, uri: Uri): Int? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                    retriever.setDataSource(uri.path)
                } else {
                    retriever.setDataSource(context, uri)
                }
                val frame = retriever.getFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                ) ?: return@withContext null
                try {
                    frame.extractSeedColor()
                } finally {
                    frame.recycle()
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    /**
     * Pure-Kotlin palette derivation from any seed ARGB color.
     * Guarantees eye-care paper backgrounds and high text contrast (>= 7:1) in both Day and Night modes.
     */
    fun derivePalettesFromSeedArgb(seedArgb: Int): ExtractedSkinPalettes {
        val hsl = argbToHsl(seedArgb)
        val hue = hsl[0]
        val baseSat = hsl[1].coerceIn(0.08f, 0.55f)

        val dayPaperTop = hslToArgb(hue, (baseSat * 0.52f).coerceIn(0.05f, 0.24f), 0.94f)
        val dayPaperBottom = hslToArgb(hue, (baseSat * 0.62f).coerceIn(0.06f, 0.28f), 0.89f)
        val dayText = hslToArgb(hue, (baseSat * 0.35f).coerceIn(0.04f, 0.18f), 0.16f)
        val dayTip = hslToArgb(hue, (baseSat * 0.35f).coerceIn(0.05f, 0.22f), 0.42f)
        val dayMenuBg = hslToArgb(hue, (baseSat * 0.48f).coerceIn(0.05f, 0.22f), 0.955f)
        val dayMenuContainer = hslToArgb(hue, (baseSat * 0.58f).coerceIn(0.06f, 0.26f), 0.90f)
        val dayAccent = hslToArgb(hue, (baseSat * 1.15f).coerceIn(0.28f, 0.62f), 0.36f)

        val nightPaperTop = hslToArgb(hue, (baseSat * 0.48f).coerceIn(0.05f, 0.24f), 0.105f)
        val nightPaperBottom = hslToArgb(hue, (baseSat * 0.48f).coerceIn(0.05f, 0.24f), 0.075f)
        val nightText = hslToArgb(hue, (baseSat * 0.28f).coerceIn(0.04f, 0.16f), 0.81f)
        val nightTip = hslToArgb(hue, (baseSat * 0.28f).coerceIn(0.04f, 0.18f), 0.54f)
        val nightMenuBg = hslToArgb(hue, (baseSat * 0.52f).coerceIn(0.06f, 0.26f), 0.135f)
        val nightMenuContainer = hslToArgb(hue, (baseSat * 0.52f).coerceIn(0.06f, 0.28f), 0.185f)
        val nightAccent = hslToArgb(hue, (baseSat * 1.15f).coerceIn(0.32f, 0.72f), 0.68f)

        return ExtractedSkinPalettes(
            seedArgb = seedArgb,
            dayPalette = ReadingSkinPalette(
                paperTopArgb = dayPaperTop,
                paperBottomArgb = dayPaperBottom,
                textArgb = dayText,
                tipArgb = dayTip,
                menuBgArgb = dayMenuBg,
                menuContainerArgb = dayMenuContainer,
                accentArgb = dayAccent,
                darkStatusIcon = true,
            ),
            nightPalette = ReadingSkinPalette(
                paperTopArgb = nightPaperTop,
                paperBottomArgb = nightPaperBottom,
                textArgb = nightText,
                tipArgb = nightTip,
                menuBgArgb = nightMenuBg,
                menuContainerArgb = nightMenuContainer,
                accentArgb = nightAccent,
                darkStatusIcon = false,
            ),
        )
    }

    internal fun argbToHsl(argb: Int): FloatArray {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2f
        val d = max - min
        val h: Float
        val s: Float
        if (d == 0f) {
            h = 0f
            s = 0f
        } else {
            s = d / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-5f)
            h = when (max) {
                r -> 60f * (((g - b) / d) % 6f)
                g -> 60f * (((b - r) / d) + 2f)
                else -> 60f * (((r - g) / d) + 4f)
            }.let { if (it < 0f) it + 360f else it }
        }
        return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    internal fun hslToArgb(h: Float, s: Float, l: Float): Int {
        val hue = ((h % 360f) + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val light = l.coerceIn(0f, 1f)
        val c = (1f - abs(2f * light - 1f)) * sat
        val x = c * (1f - abs((hue / 60f) % 2f - 1f))
        val m = light - c / 2f
        val (r1, g1, b1) = when {
            hue < 60f -> Triple(c, x, 0f)
            hue < 120f -> Triple(x, c, 0f)
            hue < 180f -> Triple(0f, c, x)
            hue < 240f -> Triple(0f, x, c)
            hue < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    internal fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        fun relLum(argb: Int): Double {
            fun ch(c: Int): Double {
                val s = (c and 0xFF) / 255.0
                return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * ch(argb ushr 16) + 0.7152 * ch(argb ushr 8) + 0.0722 * ch(argb)
        }
        val l1 = relLum(fgArgb)
        val l2 = relLum(bgArgb)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }
}
