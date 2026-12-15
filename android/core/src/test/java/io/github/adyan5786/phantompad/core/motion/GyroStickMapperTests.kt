package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.GyroVisualLook
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.ResponseCurve
import io.github.adyan5786.phantompad.core.input.ResponseCurveType
import io.github.adyan5786.phantompad.core.input.StickMath
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroStickMapperTests {

    private val stepNs = 8_000_000L

    @Test
    fun zeroSubDeadzoneAndNonFiniteInputsProduceZeroOutput() {
        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(gyroMode = GyroMode.ALWAYS, deadzone = 0.05f, smoothing = 0f),
        )
        mapper.onGyro(0f, 0f, 0f, stepNs)
        assertEquals(0.toShort(), mapper.rightX)
        assertEquals(0.toShort(), mapper.rightY)

        mapper.onGyro(0.03f, -0.03f, 0f, 2 * stepNs) // hypot ~0.0424 <= 0.05
        assertEquals(0.toShort(), mapper.rightX)
        assertEquals(0.toShort(), mapper.rightY)

        mapper.onGyro(-1.0f, 0.5f, 0f, 3 * stepNs)
        assertTrue(mapper.rightX > 0)

        mapper.onGyro(Float.NaN, 0f, 0f, 4 * stepNs)
        assertEquals(0.toShort(), mapper.rightX)
        assertEquals(0.toShort(), mapper.rightY)
    }

    @Test
    fun constantRateProducesProportionalOutputWithSeparateSensitivityAndExpoCurve() {
        val linear = GyroStickMapper(
            initialConfig = MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.LOCAL,
                sensitivityX = 1.0f,
                sensitivityY = 0.5f,
                deadzone = 0.02f,
                smoothing = 0f,
                fullScaleRadPerSec = 2.0f,
            ),
            initialRotation = LandscapeRotation.ROTATION_90,
        )
        linear.onGyro(-1.02f, 0f, 0f, stepNs)
        val xHalf = linear.rightX.toInt()
        assertEquals(16384, xHalf)
        assertEquals(0, linear.rightY.toInt())

        linear.onGyro(0f, -1.02f, 0f, 2 * stepNs)
        assertEquals(0, linear.rightX.toInt())
        assertEquals(8192, linear.rightY.toInt())

        val expo = GyroStickMapper(
            initialConfig = MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.LOCAL,
                deadzone = 0f,
                smoothing = 0f,
                fullScaleRadPerSec = 2.0f,
                accelerationCurve = ResponseCurve(ResponseCurveType.EXPO, 2.0f),
            ),
        )
        expo.onGyro(-1.0f, 0f, 0f, stepNs)
        assertEquals(8192, expo.rightX.toInt())
    }

    @Test
    fun gravityAndLocalYawSpacesWorkAcrossTiltsAndBothLandscapeRotations() {
        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.GRAVITY,
                deadzone = 0f,
                smoothing = 0f,
                fullScaleRadPerSec = 2.0f,
            ),
            initialRotation = LandscapeRotation.ROTATION_90,
        )

        // 0 deg upright (gravity along +X)
        mapper.onGravity(9.81f, 0f, 0f, stepNs)
        mapper.onGyro(-1.0f, 0f, 0f, 2 * stepNs)
        assertEquals(16384, mapper.rightX.toInt())

        // 45 deg tilt in X-Z plane: world yaw rate 1 rad/s projects onto +X and +Z
        val c45 = cos(PI / 4.0).toFloat()
        val s45 = sin(PI / 4.0).toFloat()
        mapper.onGravity(9.81f * c45, 0f, 9.81f * s45, 3 * stepNs)
        mapper.onGyro(-1.0f * c45, 0f, -1.0f * s45, 4 * stepNs)
        assertEquals(16384.0, mapper.rightX.toDouble(), 1.0)

        // 90 deg flat on table (gravity along +Z): world yaw is -rz
        mapper.onGravity(0f, 0f, 9.81f, 5 * stepNs)
        mapper.onGyro(0f, 0f, -1.0f, 6 * stepNs)
        assertEquals(16384, mapper.rightX.toInt())

        // Game rotation vector quaternion (-90 deg rotation around Y puts world +Z onto device +X)
        val rotQuatMapper = GyroStickMapper(
            initialConfig = MotionConfig(gyroMode = GyroMode.ALWAYS, deadzone = 0f, smoothing = 0f, fullScaleRadPerSec = 2.0f),
        )
        rotQuatMapper.onGameRotationVector(0f, -s45, 0f, c45, stepNs)
        rotQuatMapper.onGyro(-1.0f, 0f, 0f, 2 * stepNs)
        assertEquals(16384, rotQuatMapper.rightX.toInt())

        // LOCAL yaw + pitch flip between ROTATION_90 and ROTATION_270
        mapper.config = mapper.config.copy(yawSpace = YawSpace.LOCAL)
        mapper.rotation = LandscapeRotation.ROTATION_90
        mapper.onGyro(-1.0f, -0.5f, 0f, 7 * stepNs)
        assertEquals(16384, mapper.rightX.toInt())
        assertEquals(8192, mapper.rightY.toInt())

        mapper.rotation = LandscapeRotation.ROTATION_270
        mapper.onGyro(1.0f, 0.5f, 0f, 8 * stepNs)
        assertEquals(16384, mapper.rightX.toInt())
        assertEquals(8192, mapper.rightY.toInt())
    }

    @Test
    fun axialDiagonalAndCombinedOutputsAreClamped() {
        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.LOCAL,
                deadzone = 0f,
                smoothing = 0f,
                fullScaleRadPerSec = 2.0f,
            ),
        )

        mapper.onGyro(-10.0f, 0f, 0f, stepNs)
        assertEquals(32767, mapper.rightX.toInt())
        assertEquals(0, mapper.rightY.toInt())

        mapper.onGyro(-10.0f, -10.0f, 0f, 2 * stepNs)
        val diagMag = hypot(mapper.rightX.toDouble(), mapper.rightY.toDouble())
        assertEquals(32767.0, diagMag, 2.0)

        val combined = mapper.applyToPadState(
            PadState(buttons = 0, leftX = 0, leftY = 0, rightX = 25000, rightY = 20000, leftTrigger = 0, rightTrigger = 0),
        )
        assertTrue(hypot(combined.rightX.toDouble(), combined.rightY.toDouble()) <= 32768.0)
    }

    @Test
    fun modeSwitchingAndWideGyroWidgetDriveToggleHoldLookAndRecenter() {
        val safe = RectZone(0f, 0f, 1920f, 1080f)
        val built = ControllerWidgetLayout.build(LayoutId.WIDE, safe, hitPadPx = 0f)
        val gyroIdx = built.visuals.indexOfFirst { it.isGyroControl }
        assertTrue(gyroIdx >= 0)
        val gyroVisual = built.visuals[gyroIdx]
        val gyroRect = gyroVisual.shape as RectZone
        val gx = (gyroRect.left + gyroRect.right) * 0.5f
        val gy = (gyroRect.top + gyroRect.bottom) * 0.5f

        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(gyroMode = GyroMode.OFF, yawSpace = YawSpace.LOCAL, deadzone = 0f, smoothing = 0f),
        )
        val processor = MultiTouchProcessor(built.widgets, mapper)
        assertEquals(GyroVisualLook.DISABLED, processor.gyroVisualLook())
        mapper.onGyro(-1.5f, 0f, 0f, stepNs)
        assertEquals(0.toShort(), mapper.rightX)

        // TOGGLE mode driven by Wide GYRO widget
        mapper.config = mapper.config.copy(gyroMode = GyroMode.TOGGLE)
        processor.syncGyroState()
        assertEquals(GyroVisualLook.OFF, processor.gyroVisualLook())
        assertFalse(processor.isWidgetPressed(gyroIdx))
        assertEquals("GYRO OFF", processor.widgetDisplayLabel(gyroVisual))

        processor.onPointerDown(1L, gx, gy)
        processor.onPointerUp(1L)
        assertEquals(GyroVisualLook.ON, processor.gyroVisualLook())
        assertTrue(processor.isWidgetPressed(gyroIdx))
        assertEquals("GYRO ON", processor.widgetDisplayLabel(gyroVisual))

        mapper.onGyro(-1.25f, 0f, 0f, 2 * stepNs)
        assertTrue(processor.syncGyroState())
        assertTrue(processor.rightX > 0)

        // Second tap toggles OFF and recenters
        assertTrue(processor.onPointerDown(2L, gx, gy))
        processor.onPointerUp(2L)
        assertEquals(GyroVisualLook.OFF, processor.gyroVisualLook())
        assertEquals(0.toShort(), processor.rightX)

        // HOLD mode enables while pressed and recenters immediately on release
        mapper.config = mapper.config.copy(gyroMode = GyroMode.HOLD)
        processor.syncGyroState()
        assertEquals(GyroVisualLook.OFF, processor.gyroVisualLook())

        processor.onPointerDown(3L, gx, gy)
        assertEquals(GyroVisualLook.ON, processor.gyroVisualLook())
        mapper.onGyro(-1.25f, -0.5f, 0f, 3 * stepNs)
        assertTrue(processor.syncGyroState())
        assertTrue(processor.rightX > 0 && processor.rightY > 0)

        assertTrue(processor.onPointerUp(3L))
        assertEquals(GyroVisualLook.OFF, processor.gyroVisualLook())
        assertEquals(0.toShort(), mapper.rightX)
        assertEquals(0.toShort(), mapper.rightY)

        // Touch right stick still works when gyro is off
        val rs = built.widgets.filterIsInstance<StickWidget>().first { it.target == StickTarget.RIGHT }
        assertTrue(processor.onPointerDown(4L, rs.spec.baseCx + rs.spec.baseRadius * 0.5f, rs.spec.baseCy))
        assertTrue(processor.rightX > 0)
        assertTrue(processor.onPointerUp(4L))
    }

    @Test
    fun oneEuroSmoothingReducesJitterWithAddedLatencyUnder8MsAt125Hz() {
        val params = OneEuroFilterParams(minCutoffHz = 16f, beta = 4f, dCutoffHz = 2f)
        val filter = OneEuroFilter()

        // High-frequency jitter attenuation around 0
        var maxFiltered = 0f
        for (i in 1..40) {
            val jitter = if (i % 2 == 0) 0.2f else -0.2f
            val out = filter.filter(jitter, i * stepNs, params)
            if (i > 10) maxFiltered = maxOf(maxFiltered, abs(out))
        }
        assertTrue("Expected jitter attenuation, got max=$maxFiltered", maxFiltered < 0.08f)

        // Step response 90% rise time <= 8 ms (1 sample at 125 Hz)
        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.LOCAL,
                deadzone = 0f,
                filterParams = params,
                fullScaleRadPerSec = 2.0f,
            ),
        )
        for (i in 1..10) {
            mapper.onGyro(0f, 0f, 0f, i * stepNs)
        }
        mapper.onGyro(-1.5f, 0f, 0f, 11 * stepNs)
        val firstStepRatio = mapper.rightX / (0.75f * 32767f)
        mapper.onGyro(-1.5f, 0f, 0f, 12 * stepNs)
        val secondStepRatio = mapper.rightX / (0.75f * 32767f)
        assertTrue("Expected 90% rise within 8 ms (at most 1 extra sample): r1=$firstStepRatio r2=$secondStepRatio", secondStepRatio >= 0.90f)

        // 2 Hz sine wave phase lag <= 8.0 ms
        val sineFilter = OneEuroFilter()
        var sumSin = 0.0
        var sumCos = 0.0
        for (i in 1..250) {
            val t = i * 0.008
            val input = (1.5 * sin(2.0 * PI * 2.0 * t)).toFloat()
            val out = sineFilter.filter(input, i * stepNs, params)
            if (i > 62) {
                sumSin += out * sin(2.0 * PI * 2.0 * t)
                sumCos += out * cos(2.0 * PI * 2.0 * t)
            }
        }
        val phaseLagRad = kotlin.math.atan2(-sumCos, sumSin)
        val lagMs = (phaseLagRad / (2.0 * PI * 2.0)) * 1000.0
        assertTrue("Expected sine phase lag in 0..8.0 ms, got $lagMs ms", lagMs in 0.0..8.0)
    }

    @Test
    fun gyroMapperHotPathAndLifecycleAreZeroAllocation() {
        val fake = FakeMotionSource()
        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(gyroMode = GyroMode.ALWAYS),
        )
        val lifecycle = MotionLifecycleController(fake, mapper, mapper.config)
        lifecycle.onSessionStateChanged(PhoneSessionState.Active)

        var tick = 0L
        val bytes = AllocationProbe.minAllocatedBytes {
            tick += stepNs
            fake.emitGravity(0.2f, 0.1f, 9.8f, tick)
            fake.emitGyro(-0.8f, 0.4f, -0.3f, tick)
            val packed = mapper.combineRightStickPacked(1000, -500)
            StickMath.unpackX(packed)
        }
        assertEquals("Expected 0-alloc gyro hot path", 0L, bytes)
        lifecycle.close()
    }
}
