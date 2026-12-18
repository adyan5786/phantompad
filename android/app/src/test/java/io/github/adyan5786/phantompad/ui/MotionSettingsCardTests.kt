package io.github.adyan5786.phantompad.ui

import android.content.pm.ActivityInfo
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.motion.motionConfigForOutputChange
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionSettingsCardTests {

    @Test
    fun showStickMotionControls_visibleInStickAndHiddenInDsu() {
        assertTrue(showStickMotionControls(MotionOutput.STICK))
        assertFalse(showStickMotionControls(MotionOutput.DSU))
    }

    @Test
    fun controllerOrientationFor_locksUsbRightInDsuAndSensorLandscapeInStick() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            controllerOrientationFor(MotionOutput.DSU),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            controllerOrientationFor(MotionOutput.STICK),
        )
    }

    @Test
    fun motionConfigForOutputChange_switchingToDsuFromOffSetsAlways() {
        val updated = motionConfigForOutputChange(
            MotionConfig(gyroMode = GyroMode.OFF, motionOutput = MotionOutput.STICK),
            MotionOutput.DSU,
        )
        assertEquals(MotionOutput.DSU, updated.motionOutput)
        assertEquals(GyroMode.ALWAYS, updated.gyroMode)

        val preserved = motionConfigForOutputChange(
            MotionConfig(gyroMode = GyroMode.TOGGLE, motionOutput = MotionOutput.STICK),
            MotionOutput.DSU,
        )
        assertEquals(MotionOutput.DSU, preserved.motionOutput)
        assertEquals(GyroMode.TOGGLE, preserved.gyroMode)

        val backToStick = motionConfigForOutputChange(
            MotionConfig(gyroMode = GyroMode.OFF, motionOutput = MotionOutput.DSU),
            MotionOutput.STICK,
        )
        assertEquals(MotionOutput.STICK, backToStick.motionOutput)
        assertEquals(GyroMode.OFF, backToStick.gyroMode)
    }

    @Test
    fun gyroLabels_useMotionStreamingLabelsInDsuAndGyroAimInStick() {
        assertEquals("Gyro aim", gyroSectionTitle(MotionOutput.STICK))
        assertEquals("Motion streaming", gyroSectionTitle(MotionOutput.DSU))

        assertEquals(
            listOf(GyroMode.OFF, GyroMode.ALWAYS, GyroMode.TOGGLE, GyroMode.HOLD),
            gyroModesFor(MotionOutput.STICK),
        )
        assertEquals(
            listOf(GyroMode.OFF, GyroMode.ALWAYS, GyroMode.TOGGLE, GyroMode.HOLD),
            gyroModesFor(MotionOutput.DSU),
        )
        assertEquals("Off", gyroModeLabel(GyroMode.OFF, MotionOutput.DSU))
        assertEquals("Always", gyroModeLabel(GyroMode.ALWAYS, MotionOutput.DSU))
        assertEquals("Toggle with GYRO button", gyroModeLabel(GyroMode.TOGGLE, MotionOutput.DSU))
        assertEquals("Hold GYRO button", gyroModeLabel(GyroMode.HOLD, MotionOutput.DSU))
        assertEquals("Toggle with GYRO button", gyroModeLabel(GyroMode.TOGGLE, MotionOutput.STICK))
        assertEquals("Hold GYRO button", gyroModeLabel(GyroMode.HOLD, MotionOutput.STICK))
    }

    @Test
    fun calibrationStatusText_formatsCalibratedDateAndUncalibratedPrompt() {
        assertEquals(
            "Not calibrated: lay the phone still and tap Calibrate gyro",
            formatCalibrationStatus(null),
        )
        val ts = Instant.parse("2026-12-18T10:00:00Z").toEpochMilli()
        val bias = GyroBias(bx = 0.01f, by = -0.02f, bz = 0.005f, calibratedAtMs = ts)
        assertEquals(
            "Calibrated on Dec 18, 2026",
            formatCalibrationStatus(bias, zoneId = ZoneOffset.UTC, locale = Locale.US),
        )
        assertEquals("Gyro bias: none", formatRawGyroBias(null))
        assertEquals("Gyro bias: 0.0100, -0.0200, 0.0050 rad/s", formatRawGyroBias(bias))
    }
}
