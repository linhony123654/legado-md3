package io.legado.app.domain.model.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.legado.app.ui.main.maxRevealRadius
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class LabMotionSettingsTest {

    @Test
    fun effectiveMotionSettingsFallbackToDefaultsWhenLabDisabled() {
        val disabled = LabSettings(
            enabled = false,
            bookTransitionStyle = LabBookTransitionStyle.BookFlip3D,
            pageTransitionStyle = LabPageTransitionStyle.Depth3D,
            animationSpeed = LabAnimationSpeed.Cinematic,
            bookshelfCardMotion = true,
        )

        assertEquals(LabBookTransitionStyle.Default, disabled.effectiveBookTransitionStyle)
        assertEquals(LabPageTransitionStyle.FollowTheme, disabled.effectivePageTransitionStyle)
        assertEquals(LabAnimationSpeed.Standard, disabled.effectiveAnimationSpeed)
        assertFalse(disabled.effectiveBookshelfCardMotion)
    }

    @Test
    fun effectiveMotionSettingsApplyWhenLabEnabled() {
        val enabled = LabSettings(
            enabled = true,
            bookTransitionStyle = LabBookTransitionStyle.CircularReveal,
            pageTransitionStyle = LabPageTransitionStyle.FluidSpring,
            animationSpeed = LabAnimationSpeed.Snappy,
            bookshelfCardMotion = true,
        )

        assertEquals(LabBookTransitionStyle.CircularReveal, enabled.effectiveBookTransitionStyle)
        assertEquals(LabPageTransitionStyle.FluidSpring, enabled.effectivePageTransitionStyle)
        assertEquals(LabAnimationSpeed.Snappy, enabled.effectiveAnimationSpeed)
        assertTrue(enabled.effectiveBookshelfCardMotion)
    }

    @Test
    fun storedValueRoundTripsAndFallsBackSafely() {
        LabBookTransitionStyle.entries.forEach { style ->
            assertEquals(style, LabBookTransitionStyle.fromStoredValue(style.storedValue))
        }
        assertEquals(LabBookTransitionStyle.Default, LabBookTransitionStyle.fromStoredValue(null))
        assertEquals(LabBookTransitionStyle.Default, LabBookTransitionStyle.fromStoredValue("unknown"))

        LabPageTransitionStyle.entries.forEach { style ->
            assertEquals(style, LabPageTransitionStyle.fromStoredValue(style.storedValue))
        }
        assertEquals(LabPageTransitionStyle.FollowTheme, LabPageTransitionStyle.fromStoredValue(null))
        assertEquals(LabPageTransitionStyle.FollowTheme, LabPageTransitionStyle.fromStoredValue("legacy"))

        LabAnimationSpeed.entries.forEach { speed ->
            assertEquals(speed, LabAnimationSpeed.fromStoredValue(speed.storedValue))
        }
        assertEquals(LabAnimationSpeed.Standard, LabAnimationSpeed.fromStoredValue(null))
        assertEquals(LabAnimationSpeed.Standard, LabAnimationSpeed.fromStoredValue("turbo"))
    }

    @Test
    fun animationSpeedScalingIsMonotonicAndBounded() {
        val snappyMs = LabAnimationSpeed.Snappy.scaleMillis(400)
        val standardMs = LabAnimationSpeed.Standard.scaleMillis(400)
        val cinematicMs = LabAnimationSpeed.Cinematic.scaleMillis(400)

        assertTrue(snappyMs < standardMs)
        assertTrue(standardMs < cinematicMs)
        assertEquals(80, LabAnimationSpeed.Snappy.scaleMillis(10))

        val snappyStiff = LabAnimationSpeed.Snappy.scaleStiffness(260f)
        val standardStiff = LabAnimationSpeed.Standard.scaleStiffness(260f)
        val cinematicStiff = LabAnimationSpeed.Cinematic.scaleStiffness(260f)

        assertTrue(snappyStiff > standardStiff)
        assertTrue(standardStiff > cinematicStiff)
        assertTrue(LabAnimationSpeed.Snappy.scaleStiffness(5000f) <= 1200f)
        assertTrue(LabAnimationSpeed.Cinematic.scaleStiffness(10f) >= 80f)
    }

    @Test
    fun maxRevealRadiusCoversFarthestCorner() {
        val size = Size(1000f, 2000f)
        assertEquals(
            hypot(500f, 1000f),
            maxRevealRadius(size, Offset(500f, 1000f)),
            0.01f,
        )
        assertEquals(
            hypot(900f, 1800f),
            maxRevealRadius(size, Offset(100f, 200f)),
            0.01f,
        )
    }
}
