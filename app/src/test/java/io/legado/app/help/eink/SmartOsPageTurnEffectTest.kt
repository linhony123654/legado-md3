package io.legado.app.help.eink

import android.view.Surface
import io.legado.app.domain.model.settings.EInkWaterRippleSpeed
import org.junit.Assert.assertEquals
import org.junit.Test

class SmartOsPageTurnEffectTest {

    @Test
    fun `方向编码随显示旋转映射`() {
        val rotations = listOf(
            Surface.ROTATION_0 to (1 to 2),
            Surface.ROTATION_90 to (4 to 3),
            Surface.ROTATION_180 to (2 to 1),
            Surface.ROTATION_270 to (3 to 4),
        )
        rotations.forEach { (rotation, expected) ->
            val (forward, backward) = expected
            assertEquals(
                forward,
                SmartOsPageTurnEffect.waterRippleCommandCode(
                    forward = true, rightToLeft = false,
                    displayRotation = rotation, speed = EInkWaterRippleSpeed.Fast,
                )
            )
            assertEquals(
                backward,
                SmartOsPageTurnEffect.waterRippleCommandCode(
                    forward = false, rightToLeft = false,
                    displayRotation = rotation, speed = EInkWaterRippleSpeed.Fast,
                )
            )
        }
    }

    @Test
    fun `从右往左阅读反转方向`() {
        assertEquals(
            2,
            SmartOsPageTurnEffect.waterRippleCommandCode(
                forward = true, rightToLeft = true,
                displayRotation = Surface.ROTATION_0, speed = EInkWaterRippleSpeed.Fast,
            )
        )
    }

    @Test
    fun `速度挡位叠加标志位`() {
        val cases = listOf(
            EInkWaterRippleSpeed.Slow to 128,
            EInkWaterRippleSpeed.Standard to 64,
            EInkWaterRippleSpeed.Fast to 0,
        )
        cases.forEach { (speed, flag) ->
            assertEquals(
                1 or flag,
                SmartOsPageTurnEffect.waterRippleCommandCode(
                    forward = true, rightToLeft = false,
                    displayRotation = Surface.ROTATION_0, speed = speed,
                )
            )
        }
    }
}