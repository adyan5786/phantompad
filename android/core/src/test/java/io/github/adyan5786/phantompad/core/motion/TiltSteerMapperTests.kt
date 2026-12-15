package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.input.ResponseCurve
import io.github.adyan5786.phantompad.core.input.StickMath
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TiltSteerMapperTests {

    private val stepNs = 8_000_000L
    private val g = 9.81f

    private fun rad(deg: Double): Double = deg * PI / 180.0

    @Test
    fun bothLandscapeRotationsSteerConsistentlyFromGravityAndRotationVectors() {
        val cfg = MotionConfig(tiltEnabled = true, tiltRangeDegrees = 45f, smoothing = 0f)
        val deg = 22.5
        val s = sin(rad(deg)).toFloat()
        val c = cos(rad(deg)).toFloat()

        // Gravity: ROTATION_90 upright steer right (+22.5 deg -> +16384) and left (-22.5 deg -> -16384)
        val m90 = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
        m90.onGravity(g * c, g * s, 0f, stepNs)
        assertEquals(16384, m90.leftX.toInt())
        m90.onGravity(g * c, -g * s, 0f, 2 * stepNs)
        assertEquals(-16384, m90.leftX.toInt())

        // Gravity: ROTATION_270 upright steer right (device -X is up, device -Y is left -> gy < 0)
        val m270 = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_270)
        m270.onGravity(-g * c, -g * s, 0f, stepNs)
        assertEquals(16384, m270.leftX.toInt())
        m270.onGravity(-g * c, g * s, 0f, 2 * stepNs)
        assertEquals(-16384, m270.leftX.toInt())

        // Game rotation vector (flat +22.5 deg around X, plus non-unit scaling) and 3-component RV
        val qx = sin(rad(deg / 2.0)).toFloat()
        val qw = cos(rad(deg / 2.0)).toFloat()
        val qMapper90 = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
        qMapper90.onGameRotationVector(qx * 2f, 0f, 0f, qw * 2f, stepNs)
        assertEquals(16384, qMapper90.leftX.toInt())

        val qMapper270 = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_270)
        qMapper270.onRotationVector(-qx, 0f, 0f, stepNs)
        assertEquals(16384, qMapper270.leftX.toInt())
    }

    @Test
    fun flatUprightAndFortyFiveDegreeHoldsMatchWithoutGimbalLock() {
        val cfg = MotionConfig(tiltEnabled = true, tiltRangeDegrees = 60f, smoothing = 0f)
        val steer = 30.0
        val sinSteer = sin(rad(steer)).toFloat()
        val cosSteer = cos(rad(steer)).toFloat()

        // Upright (gz = 0)
        val upright = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
        upright.onGravity(g * cosSteer, g * sinSteer, 0f, stepNs)

        // Flat (gx = 0)
        val flat = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
        flat.onGravity(0f, g * sinSteer, g * cosSteer, stepNs)

        // 45-degree hold between upright and flat
        val c45 = cos(rad(45.0)).toFloat()
        val s45 = sin(rad(45.0)).toFloat()
        val tilted = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
        tilted.onGravity(g * cosSteer * c45, g * sinSteer, g * cosSteer * s45, stepNs)

        assertEquals(16384, upright.leftX.toInt())
        assertEquals(16384, flat.leftX.toInt())
        assertEquals(16384.0, tilted.leftX.toDouble(), 1.0)

        // Past 90 deg roll (nearly upside down at +100 deg) stays clamped at full right without flipping sign
        val past90 = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
        past90.onGravity(g * cos(rad(100.0)).toFloat(), g * sin(rad(100.0)).toFloat(), 0f, stepNs)
        assertEquals(32767, past90.leftX.toInt())
    }

    @Test
    fun rangeClampsTo20And90DegreesAndOutputClampsBeyondRange() {
        // Range < 20 clamps to 20 deg: 10 deg -> 0.5
        val tooSmall = MotionConfig(tiltEnabled = true, tiltRangeDegrees = 5f, smoothing = 0f)
        assertEquals(20f, tooSmall.effectiveTiltRangeDegrees(), 0f)
        val mSmall = TiltSteerMapper(tooSmall)
        mSmall.onGravity(g * cos(rad(10.0)).toFloat(), g * sin(rad(10.0)).toFloat(), 0f, stepNs)
        assertEquals(16384, mSmall.leftX.toInt())

        // Range > 90 clamps to 90 deg: 45 deg -> 0.5
        val tooLarge = MotionConfig(tiltEnabled = true, tiltRangeDegrees = 140f, smoothing = 0f)
        assertEquals(90f, tooLarge.effectiveTiltRangeDegrees(), 0f)
        val mLarge = TiltSteerMapper(tooLarge)
        mLarge.onGravity(g * cos(rad(45.0)).toFloat(), g * sin(rad(45.0)).toFloat(), 0f, stepNs)
        assertEquals(16384, mLarge.leftX.toInt())

        // Beyond configured range clamps cleanly to +/-32767
        val mClamp = TiltSteerMapper(MotionConfig(tiltEnabled = true, tiltRangeDegrees = 30f, smoothing = 0f))
        mClamp.onGravity(g * cos(rad(70.0)).toFloat(), g * sin(rad(70.0)).toFloat(), 0f, stepNs)
        assertEquals(32767, mClamp.leftX.toInt())
        mClamp.onGravity(g * cos(rad(-70.0)).toFloat(), g * sin(rad(-70.0)).toFloat(), 0f, 2 * stepNs)
        assertEquals(-32767, mClamp.leftX.toInt())
    }

    @Test
    fun staticAndCalibratedCenterShiftZeroAndPreserveSymmetry() {
        val baseCfg = MotionConfig(
            tiltEnabled = true,
            tiltRangeDegrees = 40f,
            tiltCenterDegrees = 15f,
            smoothing = 0f,
        )
        val m = TiltSteerMapper(baseCfg, LandscapeRotation.ROTATION_90)
        // At +15 deg -> 0
        m.onGravity(g * cos(rad(15.0)).toFloat(), g * sin(rad(15.0)).toFloat(), 0f, stepNs)
        assertEquals(0, m.leftX.toInt())

        // +35 deg (+20 from center) vs -5 deg (-20 from center) -> exact opposite halves
        m.onGravity(g * cos(rad(35.0)).toFloat(), g * sin(rad(35.0)).toFloat(), 0f, 2 * stepNs)
        val posOut = m.leftX.toInt()
        m.onGravity(g * cos(rad(-5.0)).toFloat(), g * sin(rad(-5.0)).toFloat(), 0f, 3 * stepNs)
        val negOut = m.leftX.toInt()
        assertEquals(16384, posOut)
        assertEquals(-posOut, negOut)

        // Live calibration for PITCH held at 45 deg upright/tilted back
        val pitchMapper = TiltSteerMapper(
            MotionConfig(tiltEnabled = true, tiltAxis = TiltAxis.PITCH, tiltRangeDegrees = 30f, smoothing = 0f),
            LandscapeRotation.ROTATION_90,
        )
        pitchMapper.onGravity(g * cos(rad(45.0)).toFloat(), 0f, g * sin(rad(45.0)).toFloat(), stepNs)
        val calibrated = pitchMapper.calibrateCenter()
        assertEquals(-45f, calibrated, 0.01f)
        assertEquals(0, pitchMapper.leftX.toInt())

        // Tilt +15 deg and -15 deg in pitch from calibrated center
        pitchMapper.onGravity(g * cos(rad(60.0)).toFloat(), 0f, g * sin(rad(60.0)).toFloat(), 2 * stepNs)
        val pitchPos = pitchMapper.leftX.toInt()
        pitchMapper.onGravity(g * cos(rad(30.0)).toFloat(), 0f, g * sin(rad(30.0)).toFloat(), 3 * stepNs)
        val pitchNeg = pitchMapper.leftX.toInt()
        assertEquals(16384, pitchPos)
        assertEquals(-pitchPos, pitchNeg)

        pitchMapper.clearCenterCalibration()
        assertEquals(0f, pitchMapper.effectiveCenterDegrees(), 0f)
    }

    @Test
    fun oddSymmetryHoldsAcrossAnglesWithExpoAndDeadzone() {
        val cfg = MotionConfig(
            tiltEnabled = true,
            tiltRangeDegrees = 45f,
            tiltDeadzone = 0.10f,
            tiltCurve = ResponseCurve.expo(2.0f),
            smoothing = 0f,
        )
        for (deg in listOf(0.0, 4.0, 10.0, 22.5, 35.0, 45.0, 60.0)) {
            val pos = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
            val neg = TiltSteerMapper(cfg, LandscapeRotation.ROTATION_90)
            pos.onGravity(g * cos(rad(deg)).toFloat(), g * sin(rad(deg)).toFloat(), 0f, stepNs)
            neg.onGravity(g * cos(rad(-deg)).toFloat(), g * sin(rad(-deg)).toFloat(), 0f, stepNs)
            assertEquals("Symmetry mismatch at $deg deg", -pos.leftX.toInt(), neg.leftX.toInt())
        }

        // Verify expo(2.0) with no deadzone at half range (22.5 / 45 = 0.5 -> 0.25 * 32767 = 8192)
        val expoNoDz = TiltSteerMapper(
            MotionConfig(tiltEnabled = true, tiltRangeDegrees = 45f, tiltCurve = ResponseCurve.expo(2.0f), smoothing = 0f),
        )
        expoNoDz.onGravity(g * cos(rad(22.5)).toFloat(), g * sin(rad(22.5)).toFloat(), 0f, stepNs)
        assertEquals(8192, expoNoDz.leftX.toInt())
    }

    @Test
    fun smoothingAttenuatesJitterAndTargetAxisCombinesWithPadState() {
        val smoothed = TiltSteerMapper(
            MotionConfig(tiltEnabled = true, tiltRangeDegrees = 45f, tiltSmoothing = 0.8f),
        )
        var maxOut = 0
        for (i in 1..40) {
            val jitterDeg = if (i % 2 == 0) 6.0 else -6.0
            smoothed.onGravity(g * cos(rad(jitterDeg)).toFloat(), g * sin(rad(jitterDeg)).toFloat(), 0f, i * stepNs)
            if (i > 10) maxOut = maxOf(maxOut, abs(smoothed.leftX.toInt()))
        }
        // Unsmoothed 6/45 * 32767 ~= 4369; smoothed high-frequency jitter should be strongly attenuated
        assertTrue("Expected jitter attenuation, got maxOut=$maxOut", maxOut < 2500)

        // Configurable target axes + PadState radial clamp
        val rxMapper = TiltSteerMapper(
            MotionConfig(tiltEnabled = true, tiltRangeDegrees = 45f, tiltTargetAxis = TiltOutputAxis.RIGHT_X, smoothing = 0f),
        )
        rxMapper.onGravity(g * cos(rad(45.0)).toFloat(), g * sin(rad(45.0)).toFloat(), 0f, stepNs)
        assertEquals(0, rxMapper.leftX.toInt())
        assertEquals(32767, rxMapper.rightX.toInt())

        val combined = rxMapper.applyToPadState(
            PadState(buttons = 0, leftX = 0, leftY = 0, rightX = 10000, rightY = 25000, leftTrigger = 0, rightTrigger = 0),
        )
        assertTrue(hypot(combined.rightX.toDouble(), combined.rightY.toDouble()) <= 32768.0)

        // Disabled tilt and invalid inputs produce zero
        rxMapper.config = rxMapper.config.copy(tiltEnabled = false)
        assertEquals(0, rxMapper.rightX.toInt())
        val lyMapper = TiltSteerMapper(
            MotionConfig(tiltEnabled = true, tiltTargetAxis = TiltOutputAxis.LEFT_Y, smoothing = 0f),
        )
        lyMapper.onGravity(Float.NaN, 0f, 0f, stepNs)
        assertEquals(0, lyMapper.leftY.toInt())

        assertThrows(IllegalArgumentException::class.java) { MotionConfig(tiltCenterDegrees = 181f) }
        assertThrows(IllegalArgumentException::class.java) { MotionConfig(tiltDeadzone = 1f) }
        assertThrows(IllegalArgumentException::class.java) { MotionConfig(tiltSmoothing = -0.1f) }
    }

    @Test
    fun tiltMapperAndCompositeListenerAreZeroAllocation() {
        val fake = FakeMotionSource()
        val gyro = GyroStickMapper(MotionConfig(gyroMode = GyroMode.ALWAYS, tiltEnabled = true))
        val tilt = TiltSteerMapper(MotionConfig(gyroMode = GyroMode.ALWAYS, tiltEnabled = true))
        val composite = CompositeMotionListener(gyro, tilt)
        val lifecycle = MotionLifecycleController(fake, composite, gyro.config)
        lifecycle.onSessionStateChanged(PhoneSessionState.Active)

        var tick = 0L
        val bytes = AllocationProbe.minAllocatedBytes {
            tick += stepNs
            fake.emitGravity(9.6f, 1.9f, 0.4f, tick)
            val packed = tilt.combineLeftStickPacked(1200, -800)
            StickMath.unpackX(packed)
        }
        assertEquals("Expected 0-alloc tilt hot path", 0L, bytes)
        lifecycle.close()
    }
}
