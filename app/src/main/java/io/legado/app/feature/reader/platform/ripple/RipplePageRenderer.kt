package io.legado.app.feature.reader.platform.ripple

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import timber.log.Timber

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class RipplePageRenderer(
    current: Bitmap,
    target: Bitmap,
    private var width: Float,
    private var height: Float,
) {
    private val shader = RuntimeShader(WATER_RIPPLE).apply {
        setInputShader("currentPage", pageShader(current))
        setInputShader("targetPage", pageShader(target))
    }
    private val paint = Paint().apply { shader = this@RipplePageRenderer.shader }
    private var usable = true

    fun updatePages(current: Bitmap, target: Bitmap, width: Float, height: Float) {
        this.width = width
        this.height = height
        shader.setInputShader("currentPage", pageShader(current))
        shader.setInputShader("targetPage", pageShader(target))
        usable = true
    }

    fun draw(
        canvas: Canvas,
        originX: Float,
        originY: Float,
        radius: Float,
        bandWidth: Float,
    ): Boolean {
        if (!usable || !canvas.isHardwareAccelerated) return false
        return try {
            shader.setFloatUniform("origin", originX, originY)
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform("bandWidth", bandWidth)
            canvas.drawRect(0f, 0f, width, height, paint)
            true
        } catch (error: RuntimeException) {
            Timber.tag("ReaderRipple").w(error, "Shader drawing unavailable")
            usable = false
            false
        } catch (error: OutOfMemoryError) {
            Timber.tag("ReaderRipple").w(error, "Shader drawing exceeded available memory")
            usable = false
            false
        }
    }

    private fun pageShader(bitmap: Bitmap) =
        BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            if (bitmap.width.toFloat() != width || bitmap.height.toFloat() != height) {
                setLocalMatrix(Matrix().apply { setScale(width / bitmap.width, height / bitmap.height) })
            }
        }

    private companion object {
        const val WATER_RIPPLE = """
            uniform shader currentPage;
            uniform shader targetPage;
            uniform float2 origin;
            uniform float radius;
            uniform float bandWidth;

            half4 main(float2 coord) {
                float2 radial = coord - origin;
                float distance = length(radial);
                float phase = (distance - radius) / bandWidth;
                // The refraction and lighting decay on both sides of the moving wavefront.
                float envelope = 1.0 - smoothstep(0.0, 1.0, abs(phase));
                float wave = sin(phase * 12.56637 + 1.2) * envelope * envelope;
                float2 sampleCoord = coord + radial / max(distance, 1.0) * (wave * bandWidth * 0.17);
                half reveal = half(1.0 - smoothstep(-0.14, 0.14, phase));
                half4 page = mix(currentPage.eval(sampleCoord), targetPage.eval(sampleCoord), reveal);
                half highlight = half(max(wave, 0.0) * 0.14);
                half shadow = half(max(-wave, 0.0) * 0.22);
                page.rgb = mix(page.rgb, half3(page.a), highlight) * (1.0 - shadow);
                return page;
            }
        """
    }
}
