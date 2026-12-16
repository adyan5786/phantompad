package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroCalibrationAndDriftTests {

    private val stepNs = 8_000_000L // 125 Hz

    @Test
    fun calibrationAcceptsAfterThreeSecondsAndZerosMapperBias() {
        val calibrator = GyroBiasCalibrator()
        calibrator.start()
        assertTrue(calibrator.isRunning)

        val trueBx = 0.035f
        val trueBy = -0.022f
        val trueBz = 0.015f

        var ts = 1_000_000_000L
        // 2.5 seconds -> still Running
        val steps2500ms = (2_500_000_000L / stepNs).toInt()
        for (i in 0 until steps2500ms) {
            val jitter = if (i % 2 == 0) 0.002f else -0.002f
            val done = calibrator.onSample(trueBx + jitter, trueBy - jitter, trueBz, ts, wallClockMs = 123456L)
            assertFalse(done)
            ts += stepNs
        }
        val mid = calibrator.state
        assertTrue("Expected Running before 3s, got $mid", mid is GyroCalibrationResult.Running)
        assertTrue((mid as GyroCalibrationResult.Running).progress in 0.7f..0.95f)

        // Finish >= 3.0 seconds
        var accepted: GyroCalibrationResult.Accepted? = null
        for (i in 0 until 100) {
            val jitter = if (i % 2 == 0) 0.002f else -0.002f
            if (calibrator.onSample(trueBx + jitter, trueBy - jitter, trueBz, ts, wallClockMs = 123456L)) {
                accepted = calibrator.state as GyroCalibrationResult.Accepted
                break
            }
            ts += stepNs
        }
        assertNotNull(accepted)
        val result = accepted!!
        assertFalse(calibrator.isRunning)
        assertEquals(trueBx, result.bias.bx, 0.001f)
        assertEquals(trueBy, result.bias.by, 0.001f)
        assertEquals(trueBz, result.bias.bz, 0.001f)
        assertEquals(123456L, result.bias.calibratedAtMs)

        // Verify mapper subtracts bias
        val mapper = GyroStickMapper(
            initialConfig = MotionConfig(
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.LOCAL,
                deadzone = 0f,
                smoothing = 0f,
                fullScaleRadPerSec = 2.0f,
            ),
        )
        mapper.bias = result.bias
        mapper.onGyro(trueBx, trueBy, trueBz, ts + stepNs)
        assertEquals(0, mapper.rightX.toInt())
        assertEquals(0, mapper.rightY.toInt())
    }

    @Test
    fun calibrationRejectsMovementSpikeWobbleConstantSpinNonFiniteAndInsufficientSamples() {
        // Spike > maxRate
        val spike = GyroBiasCalibrator()
        spike.start()
        assertFalse(spike.onSample(0.01f, 0.01f, 0.01f, stepNs))
        assertTrue(spike.onSample(0.50f, 0f, 0f, 2 * stepNs))
        assertEquals(
            GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.EXCESSIVE_RATE),
            spike.state,
        )

        // Wobble (spread > 0.06 rad/s while staying below maxRate 0.20)
        val wobble = GyroBiasCalibrator()
        wobble.start()
        assertFalse(wobble.onSample(-0.04f, 0f, 0f, stepNs))
        assertTrue(wobble.onSample(0.04f, 0f, 0f, 2 * stepNs))
        assertEquals(
            GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.MOVEMENT_DETECTED),
            wobble.state,
        )

        // Constant fast spin (> 0.20 rad/s)
        val spin = GyroBiasCalibrator()
        spin.start()
        assertTrue(spin.onSample(0.25f, 0f, 0f, stepNs))
        assertEquals(
            GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.EXCESSIVE_RATE),
            spin.state,
        )

        // NaN sample
        val nanCal = GyroBiasCalibrator()
        nanCal.start()
        assertTrue(nanCal.onSample(Float.NaN, 0f, 0f, stepNs))
        assertEquals(
            GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.NON_FINITE_SAMPLE),
            nanCal.state,
        )

        // Insufficient samples across 3s window
        val sparse = GyroBiasCalibrator()
        sparse.start()
        assertFalse(sparse.onSample(0.01f, 0f, 0f, 0L))
        assertTrue(sparse.onSample(0.01f, 0f, 0f, 3_100_000_000L))
        assertEquals(
            GyroCalibrationResult.Rejected(GyroCalibrationResult.RejectionReason.INSUFFICIENT_SAMPLES),
            sparse.state,
        )
    }

    @Test
    fun gyroBiasStorePersistsPerDeviceAndRejectsCorruptOrOversizeFiles() {
        val dir = Files.createTempDirectory("phantompad_bias_test").toFile()
        try {
            val file = File(dir, "gyro_bias.dat")
            val store = FileGyroBiasStore(file)

            val biasA = GyroBias(bx = 0.0125f, by = -0.008f, bz = 0.004f, calibratedAtMs = 1111L)
            val biasB = GyroBias(bx = -0.03f, by = 0.019f, bz = -0.002f, calibratedAtMs = 2222L)

            assertTrue(store.save("Google_Pixel_8", biasA))
            assertTrue(store.save("Samsung_Galaxy_S24", biasB))

            val reloaded = FileGyroBiasStore(file)
            assertEquals(biasA, reloaded.load("Google_Pixel_8"))
            assertEquals(biasB, reloaded.load("Samsung_Galaxy_S24"))
            assertNull(reloaded.load("Unknown_Device"))

            assertTrue(reloaded.clear("Google_Pixel_8"))
            assertNull(reloaded.load("Google_Pixel_8"))
            assertEquals(biasB, reloaded.load("Samsung_Galaxy_S24"))

            // Corrupt file fails closed without throwing
            file.writeText("corrupt-header\nbad\tdata\n")
            assertNull(reloaded.load("Samsung_Galaxy_S24"))

            // Non-finite values in file fail closed
            file.writeText("v1\ndev1\tNaN\t0.0\t0.0\t100\n")
            assertNull(reloaded.load("dev1"))

            // Oversize (> 16 KB) fails closed
            val huge = ByteArray(GyroBiasCodec.MAX_FILE_BYTES + 10) { 'a'.code.toByte() }
            file.writeBytes(huge)
            assertNull(reloaded.load("dev1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun driftSelfCheckPassesWhenStillWithCalibratedBiasAndFailsOnDriftOrMovement() {
        val cfg = MotionConfig(
            gyroMode = GyroMode.ALWAYS,
            yawSpace = YawSpace.LOCAL,
            deadzone = 0f,
            smoothing = 0f,
            fullScaleRadPerSec = 2.0f,
        )
        val sensorBias = GyroBias(bx = 0.08f, by = -0.06f, bz = 0.02f)

        // Pass: 60 seconds still with calibrated bias -> output within epsilon (<= 0.02)
        val passCheck = GyroDriftSelfCheck()
        passCheck.start(cfg, sensorBias)
        val totalSamples60s = (60_000_000_000L / stepNs).toInt() + 2
        var ts = 0L
        var passDone = false
        for (i in 0 until totalSamples60s) {
            val tinyNoise = if (i % 2 == 0) 0.005f else -0.005f
            if (passCheck.onSample(sensorBias.bx + tinyNoise, sensorBias.by - tinyNoise, sensorBias.bz, ts)) {
                passDone = true
                break
            }
            ts += stepNs
        }
        assertTrue(passDone)
        assertTrue("Expected Passed, got ${passCheck.state}", passCheck.state is GyroDriftCheckResult.Passed)
        val passed = passCheck.state as GyroDriftCheckResult.Passed
        assertTrue(passed.maxStickNorm <= GyroDriftSelfCheck.DEFAULT_EPSILON_NORM)

        // Fail (drift > epsilon): sensor has 0.08 rad/s bias but ZERO bias is applied -> 0.08/2.0 = 0.04 > 0.02
        val failDriftCheck = GyroDriftSelfCheck()
        failDriftCheck.start(cfg, GyroBias.ZERO)
        ts = 0L
        var failDriftDone = false
        for (i in 0 until totalSamples60s) {
            if (failDriftCheck.onSample(sensorBias.bx, sensorBias.by, sensorBias.bz, ts)) {
                failDriftDone = true
                break
            }
            ts += stepNs
        }
        assertTrue(failDriftDone)
        assertTrue("Expected Failed, got ${failDriftCheck.state}", failDriftCheck.state is GyroDriftCheckResult.Failed)
        val failedDrift = failDriftCheck.state as GyroDriftCheckResult.Failed
        assertEquals(GyroDriftCheckResult.FailureReason.DRIFT_EXCEEDED, failedDrift.reason)
        assertTrue(failedDrift.maxStickNorm > GyroDriftSelfCheck.DEFAULT_EPSILON_NORM)

        // Fail (movement detected during 60s window)
        val failMoveCheck = GyroDriftSelfCheck()
        failMoveCheck.start(cfg, sensorBias)
        assertFalse(failMoveCheck.onSample(sensorBias.bx, sensorBias.by, sensorBias.bz, 0L))
        assertTrue(failMoveCheck.onSample(sensorBias.bx + 0.15f, sensorBias.by, sensorBias.bz, stepNs))
        val failedMove = failMoveCheck.state as GyroDriftCheckResult.Failed
        assertEquals(GyroDriftCheckResult.FailureReason.MOVEMENT_DETECTED, failedMove.reason)
    }

    @Test
    fun recenterControlAndMotionPadPipelineWireIntoPadStateForBothLayouts() {
        val safe = RectZone(0f, 0f, 1920f, 1080f)
        for (layoutId in listOf(LayoutId.WIDE, LayoutId.XBOX)) {
            val built = ControllerWidgetLayout.build(layoutId, safe, hitPadPx = 0f)
            val centerIdx = built.visuals.indexOfFirst { it.isRecenterControl }
            assertTrue("Missing CENTER recenter control in $layoutId", centerIdx >= 0)
            val centerRect = built.visuals[centerIdx].shape as RectZone
            val cx = (centerRect.left + centerRect.right) * 0.5f
            val cy = (centerRect.top + centerRect.bottom) * 0.5f

            val pipeline = MotionPadPipeline()
            pipeline.setConfig(
                MotionConfig(
                    gyroMode = GyroMode.ALWAYS,
                    yawSpace = YawSpace.LOCAL,
                    deadzone = 0f,
                    smoothing = 0f,
                    tiltEnabled = true,
                    tiltRangeDegrees = 45f,
                    fullScaleRadPerSec = 2.0f,
                ),
            )
            var emittedCount = 0
            var lastRightX: Short = 0
            var lastLeftX: Short = 0
            pipeline.outputSink = PadOutputSink { _, lx, _, rx, _, _, _, _, _, _, _, _, _, _ ->
                emittedCount++
                lastLeftX = lx
                lastRightX = rx
            }

            // Motion drives PadState sticks
            val tiltRad = 22.5 * PI / 180.0
            pipeline.onGravity(9.81f * cos(tiltRad).toFloat(), 9.81f * sin(tiltRad).toFloat(), 0f, stepNs)
            pipeline.onGyro(-1.0f, 0f, 0f, 2 * stepNs)
            assertTrue(emittedCount >= 2)
            assertEquals(16384, lastLeftX.toInt())
            assertEquals(16384, lastRightX.toInt())

            // Pressing CENTER recenter button in MultiTouchProcessor zeroes gyro & calibrates tilt center to current 22.5 deg
            val processor = MultiTouchProcessor(built.widgets, pipeline.gyroMapper, pipeline.tiltMapper)
            pipeline.withLock {
                processor.onPointerDown(1L, cx, cy)
                assertTrue(processor.isWidgetPressed(centerIdx))
                val changed = pipeline.syncFromProcessorLocked(processor)
                assertTrue(changed)
            }
            pipeline.emitSnapshotIfChanged(true)
            val afterCenter = pipeline.snapshotPadState()
            assertEquals(0, afterCenter.leftX.toInt())
            assertEquals(0, afterCenter.rightX.toInt())
            assertEquals(PadButtons.NONE, afterCenter.buttons)

            // Touch left stick still works after recenter
            val ls = built.widgets.filterIsInstance<StickWidget>().first { it.target == StickTarget.LEFT }
            pipeline.withLock {
                processor.onPointerUp(1L)
                processor.onPointerDown(2L, ls.spec.baseCx + ls.spec.baseRadius * 0.5f, ls.spec.baseCy)
                val changed = pipeline.syncFromProcessorLocked(processor)
                assertTrue(changed)
            }
            assertTrue(pipeline.snapshotPadState().leftX > 0)
        }
    }

    @Test
    fun calibrationDriftCheckAndMotionPadPipelineAreZeroAllocation() {
        val calibrator = GyroBiasCalibrator(durationNs = 1_000_000_000_000L)
        calibrator.start()
        var ts = stepNs
        val calBytes = AllocationProbe.minAllocatedBytes {
            ts += stepNs
            calibrator.onSample(0.01f, -0.01f, 0.005f, ts)
        }
        assertEquals("Expected 0-alloc calibrator hot path", 0L, calBytes)

        val drift = GyroDriftSelfCheck(durationNs = 1_000_000_000_000L)
        val cfg = MotionConfig(gyroMode = GyroMode.ALWAYS, deadzone = 0f, smoothing = 0f)
        drift.start(cfg, GyroBias.ZERO)
        val driftBytes = AllocationProbe.minAllocatedBytes {
            ts += stepNs
            drift.onSample(0f, 0f, 0f, ts)
        }
        assertEquals("Expected 0-alloc drift self-check hot path", 0L, driftBytes)

        val pipeline = MotionPadPipeline()
        pipeline.setConfig(MotionConfig(gyroMode = GyroMode.ALWAYS, tiltEnabled = true))
        val pipeBytes = AllocationProbe.minAllocatedBytes {
            ts += stepNs
            pipeline.onGravity(9.8f, 0.5f, 0f, ts)
            pipeline.onGyro(-0.5f, 0.25f, 0f, ts)
        }
        assertEquals("Expected 0-alloc MotionPadPipeline hot path", 0L, pipeBytes)
    }
}
