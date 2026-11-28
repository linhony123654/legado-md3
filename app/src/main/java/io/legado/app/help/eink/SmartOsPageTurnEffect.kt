package io.legado.app.help.eink

import android.os.Build
import android.util.Log
import android.view.Surface
import io.legado.app.domain.model.settings.EInkWaterRippleSpeed
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

/**
 * 掌阅 SmartOS 4.0+ 的 EPD 驱动级水波纹翻页。
 * 移植自 Shihon（conezcc/Shihon，Apache-2.0）的 SmartOsPageTurnEffect：
 * 在新页上屏前向 EPDC 驱动发送 next-effect-type，由驱动在下一次刷新时
 * 以水波纹方式过渡，应用侧不做任何动画。
 */
object SmartOsPageTurnEffect {
    private const val TAG = "SmartOsPageTurnEffect"
    private const val EPDC_DEVICE_CLASS = "android.eink.EPDCDevice"
    private const val SMART_OS_VERSION_PROPERTY = "ro.build.versionCode"
    private const val MINIMUM_SMART_OS_MAJOR_VERSION = 4

    private val nativePostCommand: Method? by lazy {
        runCatching {
            Class.forName(EPDC_DEVICE_CLASS)
                .getMethod("nativePostCommand", String::class.java)
        }.getOrNull()
    }

    val isSupported: Boolean by lazy {
        val isIReaderDevice = Build.MANUFACTURER.equals("iReader", ignoreCase = true) ||
            Build.BRAND.equals("iReader", ignoreCase = true)
        if (!isIReaderDevice) return@lazy false
        val smartOsMajorVersion = readSystemProperty(SMART_OS_VERSION_PROPERTY)
            ?.substringBefore('.')
            ?.toIntOrNull()
        smartOsMajorVersion != null &&
            smartOsMajorVersion >= MINIMUM_SMART_OS_MAJOR_VERSION &&
            nativePostCommand != null
    }

    /** 必须在新页绘制上屏之前调用，驱动只对"下一次刷新"应用该效果。 */
    fun prepare(
        forward: Boolean,
        displayRotation: Int,
        speed: EInkWaterRippleSpeed,
        rightToLeft: Boolean = false,
    ) {
        if (!isSupported) return
        val code = waterRippleCommandCode(forward, rightToLeft, displayRotation, speed)
        runCatching { nativePostCommand?.invoke(null, "next-effect-type $code") }
            .onFailure { Log.w(TAG, "Failed to request water ripple effect", it) }
    }

    internal fun waterRippleCommandCode(
        forward: Boolean,
        rightToLeft: Boolean,
        displayRotation: Int,
        speed: EInkWaterRippleSpeed,
    ): Int {
        val systemForward = if (rightToLeft) !forward else forward
        val direction = when (displayRotation) {
            Surface.ROTATION_90 -> if (systemForward) 4 else 3
            Surface.ROTATION_180 -> if (systemForward) 2 else 1
            Surface.ROTATION_270 -> if (systemForward) 3 else 4
            else -> if (systemForward) 1 else 2
        }
        val speedFlag = when (speed) {
            EInkWaterRippleSpeed.Slow -> 128
            EInkWaterRippleSpeed.Standard -> 64
            EInkWaterRippleSpeed.Fast -> 0
        }
        return direction or speedFlag
    }

    private fun readSystemProperty(name: String): String? {
        runCatching {
            val get = Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
            (get.invoke(null, name) as? String)?.takeIf { it.isNotBlank() }
        }.getOrNull()?.let { return it }
        return runCatching {
            val process = ProcessBuilder("/system/bin/getprop", name)
                .redirectErrorStream(true)
                .start()
            try {
                if (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    return null
                }
                process.inputStream.bufferedReader().use { it.readText() }
                    .trim()
                    .takeIf { it.isNotBlank() }
            } finally {
                process.destroy()
            }
        }.getOrNull()
    }
}
