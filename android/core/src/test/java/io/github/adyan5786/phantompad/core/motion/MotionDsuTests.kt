package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.input.ButtonWidget
import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.InputWidget
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.StateFrameSink
import io.github.adyan5786.phantompad.core.pad.StateSender
import io.github.adyan5786.phantompad.core.protocol.FrameReader
import io.github.adyan5786.phantompad.core.protocol.MutableFrameHeader
import io.github.adyan5786.phantompad.core.protocol.MutableStatePayload
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.protocol.ProtocolErrorCode
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionDsuTests {

    @Test
    fun wireEncodingScalesClampsAndHandlesNonFinite() {
        // 1 rad/s = 57.2957795 deg/s -> * 16 = 916.732 -> 917
        assertEquals(917.toShort(), MotionWireEncoding.encodeGyroRadPerSec(1.0f))
        assertEquals((-917).toShort(), MotionWireEncoding.encodeGyroRadPerSec(-1.0f))
        assertEquals(Short.MAX_VALUE, MotionWireEncoding.encodeGyroRadPerSec(1000.0f))
        assertEquals(Short.MIN_VALUE, MotionWireEncoding.encodeGyroRadPerSec(-1000.0f))
        assertEquals(0.toShort(), MotionWireEncoding.encodeGyroRadPerSec(Float.NaN))
        assertEquals(0.toShort(), MotionWireEncoding.encodeGyroRadPerSec(Float.POSITIVE_INFINITY))

        // 1 g = 9.80665 m/s^2 -> 4096
        assertEquals(4096.toShort(), MotionWireEncoding.encodeAccelMps2(9.80665f))
        assertEquals((-4096).toShort(), MotionWireEncoding.encodeAccelMps2(-9.80665f))
        assertEquals(Short.MAX_VALUE, MotionWireEncoding.encodeAccelMps2(200.0f))
        assertEquals(Short.MIN_VALUE, MotionWireEncoding.encodeAccelMps2(-200.0f))
        assertEquals(0.toShort(), MotionWireEncoding.encodeAccelMps2(Float.NaN))
        assertEquals(0.toShort(), MotionWireEncoding.encodeAccelMps2(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun dsuModeBypassesStickMappersSubtractsBiasAndSetsValidFlag() {
        val pipeline = MotionPadPipeline()
        pipeline.setConfig(
            MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                tiltEnabled = true,
                tiltTargetAxis = TiltOutputAxis.LEFT_X,
                motionOutput = MotionOutput.DSU,
            ),
        )
        pipeline.setBias(GyroBias(bx = 0.5f, by = -0.25f, bz = 0.1f, calibratedAtMs = 1L))
        pipeline.updateTouchState(PadButtons.A, 1000, -2000, 3000, -4000, 12, 34)

        // Feed tilt + gyro + accel samples
        pipeline.onGameRotationVector(0.3f, 0.2f, 0.1f, 0.9f, 1_000_000L)
        pipeline.onGyro(1.5f, -0.25f, 0.1f, 2_000_000L)
        pipeline.onAccel(0f, 4.903325f, 9.80665f, 2_500_000L)

        // Sticks remain strictly touch-only (both gyro-to-stick and tilt-to-stick bypassed)
        assertEquals(1000.toShort(), pipeline.outLeftX)
        assertEquals((-2000).toShort(), pipeline.outLeftY)
        assertEquals(3000.toShort(), pipeline.outRightX)
        assertEquals((-4000).toShort(), pipeline.outRightY)

        // Calibrated gyro (bias subtracted): (1.0, 0.0, 0.0) rad/s -> (917, 0, 0)
        assertEquals(917.toShort(), pipeline.outGyroX)
        assertEquals(0.toShort(), pipeline.outGyroY)
        assertEquals(0.toShort(), pipeline.outGyroZ)
        assertEquals(0.toShort(), pipeline.outAccelX)
        assertEquals(2048.toShort(), pipeline.outAccelY)
        assertEquals(4096.toShort(), pipeline.outAccelZ)
        assertEquals(ProtocolConstants.MOTION_FLAG_VALID, pipeline.outMotionFlags)
    }

    @Test
    fun stickModeLeavesMotionBlockZero() {
        val pipeline = MotionPadPipeline()
        pipeline.setConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.STICK))
        pipeline.onGyro(1.0f, 0.5f, 0.0f, 1_000_000L)
        pipeline.onAccel(0f, 0f, 9.80665f, 1_500_000L)

        assertEquals(0.toShort(), pipeline.outGyroX)
        assertEquals(0.toShort(), pipeline.outGyroY)
        assertEquals(0.toShort(), pipeline.outGyroZ)
        assertEquals(0.toShort(), pipeline.outAccelX)
        assertEquals(0.toShort(), pipeline.outAccelY)
        assertEquals(0.toShort(), pipeline.outAccelZ)
        assertEquals(0, pipeline.outMotionFlags)
    }

    @Test
    fun gyroWidgetGatesDsuStreamingInToggleAndHoldModes() {
        val widgets = arrayOf<InputWidget>(
            ButtonWidget(id = 1, hitShape = CircleZone(100f, 100f, 50f), buttonMask = PadButtons.NONE, isGyroControl = true),
        )
        val pipeline = MotionPadPipeline()
        val processor = MultiTouchProcessor(widgets, pipeline.gyroMapper, pipeline.tiltMapper)

        // TOGGLE mode: starts off, tap turns on, tap turns off
        pipeline.setConfig(MotionConfig(gyroMode = GyroMode.TOGGLE, motionOutput = MotionOutput.DSU))
        pipeline.onGyro(1.0f, 0f, 0f, 1_000_000L)
        pipeline.onAccel(0f, 0f, 9.80665f, 1_000_000L)
        assertEquals(0, pipeline.outMotionFlags)

        processor.onPointerDown(1L, 100f, 100f)
        processor.onPointerUp(1L)
        pipeline.withLock { pipeline.syncFromProcessorLocked(processor) }
        pipeline.onGyro(1.0f, 0f, 0f, 2_000_000L)
        pipeline.onAccel(0f, 0f, 9.80665f, 2_000_000L)
        assertEquals(ProtocolConstants.MOTION_FLAG_VALID, pipeline.outMotionFlags)
        assertEquals(917.toShort(), pipeline.outGyroX)

        processor.onPointerDown(2L, 100f, 100f)
        processor.onPointerUp(2L)
        pipeline.withLock { pipeline.syncFromProcessorLocked(processor) }
        assertEquals(0, pipeline.outMotionFlags)
        assertEquals(0.toShort(), pipeline.outGyroX)
        assertEquals(0.toShort(), pipeline.outAccelZ)

        // HOLD mode: active only while held
        pipeline.setConfig(MotionConfig(gyroMode = GyroMode.HOLD, motionOutput = MotionOutput.DSU))
        processor.onPointerDown(3L, 100f, 100f)
        pipeline.withLock { pipeline.syncFromProcessorLocked(processor) }
        pipeline.onGyro(1.0f, 0f, 0f, 3_000_000L)
        assertEquals(ProtocolConstants.MOTION_FLAG_VALID, pipeline.outMotionFlags)
        assertEquals(917.toShort(), pipeline.outGyroX)

        processor.onPointerUp(3L)
        pipeline.withLock { pipeline.syncFromProcessorLocked(processor) }
        assertEquals(0, pipeline.outMotionFlags)
        assertEquals(0.toShort(), pipeline.outGyroX)
    }

    @Test
    fun stateSenderEncodesDsuMotionBlockIntoStateFrame() {
        val clock = FakeClock()
        var lastFrame: ByteArray? = null
        val sender = StateSender(clock, 0x12345678L, StateFrameSink { buf, len ->
            lastFrame = buf.copyOf(len)
        })
        sender.start()
        clock.advanceMs(10L)
        sender.submitState(
            buttons = PadButtons.A,
            leftX = 0,
            leftY = 0,
            rightX = 0,
            rightY = 0,
            leftTrigger = 0,
            rightTrigger = 0,
            gyroX = 1600,
            gyroY = -800,
            gyroZ = 32767,
            accelX = -4096,
            accelY = 2048,
            accelZ = 4096,
            motionFlags = ProtocolConstants.MOTION_FLAG_VALID,
        )

        val frame = lastFrame!!
        val h = MutableFrameHeader()
        val s = MutableStatePayload()
        assertEquals(ProtocolErrorCode.NONE, FrameReader.tryReadStateFrame(frame, 0, frame.size, h, s))
        assertTrue(s.motionFlags == ProtocolConstants.MOTION_FLAG_VALID)
        assertEquals(1600.toShort(), s.gyroX)
        assertEquals((-800).toShort(), s.gyroY)
        assertEquals(32767.toShort(), s.gyroZ)
        assertEquals((-4096).toShort(), s.accelX)
        assertEquals(2048.toShort(), s.accelY)
        assertEquals(4096.toShort(), s.accelZ)
    }

    @Test
    fun companionModeDsuZerosSticksEvenWithTiltEnabledAndTouchState() {
        val pipeline = MotionPadPipeline()
        pipeline.updateTouchState(PadButtons.A, 5000, -5000, 7000, -7000, 100, 200)
        pipeline.setCompanionMode(true)
        pipeline.setConfig(
            MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                tiltEnabled = true,
                tiltTargetAxis = TiltOutputAxis.LEFT_X,
                motionOutput = MotionOutput.DSU,
            ),
        )
        pipeline.onGravity(9.81f * 0.7f, 9.81f * 0.7f, 0f, 1_000_000L)
        pipeline.onGyro(1.0f, 0.5f, -0.25f, 2_000_000L)

        assertEquals(PadButtons.NONE, pipeline.outButtons)
        assertEquals(0, pipeline.outLeftTrigger)
        assertEquals(0, pipeline.outRightTrigger)
        assertEquals(0.toShort(), pipeline.outLeftX)
        assertEquals(0.toShort(), pipeline.outLeftY)
        assertEquals(0.toShort(), pipeline.outRightX)
        assertEquals(0.toShort(), pipeline.outRightY)
        assertTrue((pipeline.outMotionFlags and ProtocolConstants.MOTION_FLAG_VALID) != 0)
        assertEquals(917.toShort(), pipeline.outGyroX)

        // Switching to explicit Sticks mode in Companion still allows motion sticks while touch stays 0
        pipeline.setConfig(
            MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                tiltEnabled = false,
                deadzone = 0f,
                smoothing = 0f,
                motionOutput = MotionOutput.STICK,
            ),
        )
        pipeline.onGyro(0f, -1.0f, 0f, 10_000_000L)
        assertEquals(PadButtons.NONE, pipeline.outButtons)
        assertEquals(0.toShort(), pipeline.outLeftX)
        assertEquals(0.toShort(), pipeline.outLeftY)
        assertTrue(pipeline.outRightY != 0.toShort())
    }

    @Test
    fun dsuGravityTiltIndicatorPersistsSmoothsRecentersAndResets() {
        val pipeline = MotionPadPipeline()
        pipeline.setConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU))

        val g = MotionWireEncoding.STANDARD_GRAVITY_MPS2.toFloat()
        // Initial steady tilt (ay = +0.5g, ax = -0.3g) seeds smoothed indicator
        pipeline.onAccel(-0.3f * g, 0.5f * g, 0.8f * g, 1_000_000L)
        assertEquals(0.5f, pipeline.outDsuTiltX, 0.001f)
        assertEquals(-0.3f, pipeline.outDsuTiltY, 0.001f)

        // Holding tilted phone keeps dot deflected (does not snap back to 0)
        repeat(10) { i ->
            pipeline.onAccel(-0.3f * g, 0.5f * g, 0.8f * g, (i + 2) * 10_000_000L)
        }
        assertEquals(0.5f, pipeline.outDsuTiltX, 0.001f)
        assertEquals(-0.3f, pipeline.outDsuTiltY, 0.001f)

        // Recenter captures current tilt as zero reference
        pipeline.recenter()
        assertEquals(0f, pipeline.outDsuTiltX, 0.001f)
        assertEquals(0f, pipeline.outDsuTiltY, 0.001f)

        // Subsequent tilt deflects relative to recentered reference
        repeat(20) { i ->
            pipeline.onAccel(0f, 0.8f * g, 0.6f * g, (i + 20) * 10_000_000L)
        }
        assertTrue("Expected positive tilt X after recenter, got ${pipeline.outDsuTiltX}", pipeline.outDsuTiltX > 0.25f)
        assertTrue("Expected positive tilt Y after recenter, got ${pipeline.outDsuTiltY}", pipeline.outDsuTiltY > 0.25f)

        // Reset clears everything back to zero
        pipeline.reset()
        assertEquals(0f, pipeline.outDsuTiltX, 0f)
        assertEquals(0f, pipeline.outDsuTiltY, 0f)
    }

    @Test
    fun dsuTiltPoseParityAndImmediateRecenterZeroing() {
        val g = MotionWireEncoding.STANDARD_GRAVITY_MPS2.toFloat()

        // Pose table matching PC DsuMotionConverter (AccelX=ay, AccelZ=ax) & LiveInputVisualizerViewModel
        // (TiltX=clamp(AccelX,-1,1), TiltY=clamp(AccelZ,-1,1))
        val poses = listOf(
            // (ax/g, ay/g, az/g, expectedOutX, expectedOutY)
            floatArrayOf(0f, 0f, 1f, 0f, 0f),           // flat
            floatArrayOf(0f, 0.5f, 0.866f, 0.5f, 0f),   // tilt right
            floatArrayOf(0f, -0.5f, 0.866f, -0.5f, 0f), // tilt left
            floatArrayOf(0.5f, 0f, 0.866f, 0f, 0.5f),   // pitch up (+Y up)
            floatArrayOf(-0.5f, 0f, 0.866f, 0f, -0.5f), // pitch down (-Y down)
            floatArrayOf(0.5f, -0.5f, 0.707f, -0.5f, 0.5f), // combined top-left
        )
        for (pose in poses) {
            val p = MotionPadPipeline()
            p.setConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU))
            p.onAccel(pose[0] * g, pose[1] * g, pose[2] * g, 1_000_000L)
            assertEquals(pose[3], p.outDsuTiltX, 0.001f)
            assertEquals(pose[4], p.outDsuTiltY, 0.001f)
        }

        // Recenter BEFORE EMA finishes converging snaps reference to latest raw accel and stays (0, 0)
        val p2 = MotionPadPipeline()
        p2.setConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU))
        p2.onAccel(0f, 0f, g, 1_000_000L)
        // Single sample at new tilted pose (-0.8g, +0.1g) -> EMA hasn't converged yet
        p2.onAccel(0.1f * g, -0.8f * g, 0.59f * g, 2_000_000L)
        p2.recenter()
        assertEquals(0f, p2.outDsuTiltX, 0.0001f)
        assertEquals(0f, p2.outDsuTiltY, 0.0001f)
        repeat(10) { i ->
            p2.onAccel(0.1f * g, -0.8f * g, 0.59f * g, (i + 3) * 10_000_000L)
            assertEquals(0f, p2.outDsuTiltX, 0.0001f)
            assertEquals(0f, p2.outDsuTiltY, 0.0001f)
        }

        // Recenter BEFORE first accel sample captures the first arriving sample as zero
        val p3 = MotionPadPipeline()
        p3.setConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU))
        p3.recenter()
        p3.onAccel(0.25f * g, -0.75f * g, 0.6f * g, 1_000_000L)
        assertEquals(0f, p3.outDsuTiltX, 0.0001f)
        assertEquals(0f, p3.outDsuTiltY, 0.0001f)
        repeat(5) { i ->
            p3.onAccel(0.25f * g, -0.75f * g, 0.6f * g, (i + 2) * 10_000_000L)
            assertEquals(0f, p3.outDsuTiltX, 0.0001f)
            assertEquals(0f, p3.outDsuTiltY, 0.0001f)
        }
    }
}
