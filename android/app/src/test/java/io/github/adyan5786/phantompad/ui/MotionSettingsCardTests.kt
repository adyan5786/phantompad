package io.github.adyan5786.phantompad.ui

import android.content.pm.ActivityInfo
import android.view.Surface
import io.github.adyan5786.phantompad.core.input.ButtonWidget
import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.EdgeGuard
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickSpec
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.layout.LayoutOrientation
import io.github.adyan5786.phantompad.core.motion.GyroBias
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.LandscapeRotation
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.MotionPadPipeline
import io.github.adyan5786.phantompad.core.motion.PadOutputSink
import io.github.adyan5786.phantompad.core.motion.YawSpace
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.hostLayoutPrefKeysMatching
import io.github.adyan5786.phantompad.motion.LayoutMotionStore
import io.github.adyan5786.phantompad.motion.MotionPrefStore
import io.github.adyan5786.phantompad.motion.effectiveMotionConfigForLayout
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
    fun showGyroSensitivitySlider_hiddenWhenGyroOffOrDsu() {
        assertFalse(showGyroSensitivitySlider(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.OFF)))
        assertTrue(showGyroSensitivitySlider(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.ALWAYS)))
        assertTrue(showGyroSensitivitySlider(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.TOGGLE)))
        assertTrue(showGyroSensitivitySlider(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.HOLD)))
        assertFalse(showGyroSensitivitySlider(MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS)))
    }

    @Test
    fun motionOutputLabelsAndDescriptions_areAlignedAndHaveNoEmulatorNames() {
        assertEquals("Controller sticks", motionOutputLabel(MotionOutput.STICK))
        assertEquals("Native motion (DSU / PS4)", motionOutputLabel(MotionOutput.DSU))

        val stick = motionOutputDescription(MotionOutput.STICK)
        val dsu = motionOutputDescription(MotionOutput.DSU)
        assertTrue(stick.contains("right stick", ignoreCase = true))
        assertEquals(
            "Sends real gyro to PC games (DualShock 4 mode) or emulators (DSU). Hold the phone with the USB port on the right.",
            dsu,
        )
        val banned = listOf("Eden", "Dolphin", "Cemu", "Yuzu", "Ryujinx", "PCSX2", "RPCS3", "RetroArch")
        for (name in banned) {
            assertFalse("Unexpected emulator name $name in stick label", motionOutputLabel(MotionOutput.STICK).contains(name, ignoreCase = true))
            assertFalse("Unexpected emulator name $name in dsu label", motionOutputLabel(MotionOutput.DSU).contains(name, ignoreCase = true))
            assertFalse("Unexpected emulator name $name in stick desc", stick.contains(name, ignoreCase = true))
            assertFalse("Unexpected emulator name $name in dsu desc", dsu.contains(name, ignoreCase = true))
        }
    }

    @Test
    fun controllerOrientationFor_locksUsbRightInDsuAndAlwaysKeepsPortraitForPortraitLayouts() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            controllerOrientationFor(MotionOutput.DSU, LayoutOrientation.LANDSCAPE, isDsuActive = true),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            controllerOrientationFor(MotionOutput.DSU, LayoutOrientation.PORTRAIT, isDsuActive = true),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            controllerOrientationFor(MotionOutput.STICK, LayoutOrientation.PORTRAIT, isDsuActive = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            controllerOrientationFor(MotionOutput.DSU, LayoutOrientation.PORTRAIT, isDsuActive = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            controllerOrientationFor(MotionOutput.STICK, LayoutOrientation.LANDSCAPE, isDsuActive = false),
        )
        assertFalse(isNativeDsuAllowed(LayoutOrientation.PORTRAIT))
        assertTrue(isNativeDsuAllowed(LayoutOrientation.LANDSCAPE))
        assertEquals(
            MotionUiMode.OFF,
            motionUiModeFor(
                MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS, tiltEnabled = false),
                LayoutOrientation.PORTRAIT,
            ),
        )
        val clamped = effectiveMotionConfigForLayout(
            MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS),
            LayoutOrientation.PORTRAIT,
        )
        assertEquals(MotionOutput.STICK, clamped.motionOutput)
        assertEquals(GyroMode.OFF, clamped.gyroMode)
        assertEquals(
            "Native motion (DSU / PS4) requires a landscape layout. Portrait motion is planned for v1.5.0.",
            PORTRAIT_DSU_NOTE,
        )
        val mm = BuiltinLayouts.MEDIA_MOUSE
        val mouseLeft = mm.widgets.first { it.id == "mouse_left" }
        val mouseRight = mm.widgets.first { it.id == "mouse_right" }
        assertTrue("mouse_left bottom must clear portrait Exit pill", mouseLeft.y + mouseLeft.h < 0.925f)
        assertTrue("mouse_right bottom must clear portrait Exit pill", mouseRight.y + mouseRight.h < 0.925f)
    }

    @Test
    fun motionUiModeFor_mapsOffSticksAndNativeDsu() {
        assertEquals(MotionUiMode.OFF, motionUiModeFor(MotionConfig.OFF))
        assertEquals(
            MotionUiMode.OFF,
            motionUiModeFor(MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.OFF, tiltEnabled = false)),
        )
        assertEquals(
            MotionUiMode.STICKS,
            motionUiModeFor(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.TOGGLE)),
        )
        assertEquals(
            MotionUiMode.STICKS,
            motionUiModeFor(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.OFF, tiltEnabled = true)),
        )
        assertEquals(
            MotionUiMode.NATIVE_DSU,
            motionUiModeFor(MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS)),
        )
        assertEquals("Off", motionUiModeLabel(MotionUiMode.OFF))
        assertEquals("Sticks", motionUiModeLabel(MotionUiMode.STICKS))
        assertEquals("Native (DSU / PS4)", motionUiModeLabel(MotionUiMode.NATIVE_DSU))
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
            listOf(GyroMode.ALWAYS, GyroMode.TOGGLE, GyroMode.HOLD),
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

    @Test
    fun displayRotationCache_tracksFlipsInStickModeAndLocksUsbRightInDsu() {
        val pipeline = MotionPadPipeline()
        pipeline.setConfig(
            MotionConfig(
                motionOutput = MotionOutput.STICK,
                gyroMode = GyroMode.ALWAYS,
                yawSpace = YawSpace.LOCAL,
                deadzone = 0f,
                smoothing = 0f,
                fullScaleRadPerSec = 2.0f,
                tiltEnabled = true,
                tiltRangeDegrees = 45f,
                tiltSmoothing = 0f,
            ),
        )
        val cache = DisplayRotationCache { rot -> pipeline.setRotation(rot) }
        assertEquals(LandscapeRotation.ROTATION_90, cache.current)
        assertEquals(LandscapeRotation.ROTATION_90, pipeline.cachedRotation)

        // Initial ROTATION_90: gyro pitch (-cy) and tilt (+gy) steer positive
        cache.updateFromSurfaceRotation(Surface.ROTATION_90, MotionOutput.STICK)
        pipeline.onGyro(0f, -1.0f, 0f, 8_000_000L)
        assertTrue(pipeline.outRightY > 0)
        pipeline.onGravity(9.81f * 0.9238795f, 9.81f * 0.38268343f, 0f, 8_000_000L)
        assertTrue(pipeline.outLeftX > 0)

        // 180-degree flip during session to ROTATION_270
        cache.updateFromSurfaceRotation(Surface.ROTATION_270, MotionOutput.STICK)
        assertEquals(LandscapeRotation.ROTATION_270, cache.current)
        assertEquals(LandscapeRotation.ROTATION_270, pipeline.cachedRotation)
        assertEquals(LandscapeRotation.ROTATION_270, pipeline.gyroMapper.rotation)
        assertEquals(LandscapeRotation.ROTATION_270, pipeline.tiltMapper.rotation)

        // In ROTATION_270, +cy pitches up (+rightY) and -gy steers right (+leftX)
        pipeline.onGyro(0f, 1.0f, 0f, 16_000_000L)
        assertTrue(pipeline.outRightY > 0)
        pipeline.onGravity(-9.81f * 0.9238795f, -9.81f * 0.38268343f, 0f, 16_000_000L)
        assertTrue(pipeline.outLeftX > 0)

        // Flip back to ROTATION_90
        cache.updateFromSurfaceRotation(Surface.ROTATION_90, MotionOutput.STICK)
        assertEquals(LandscapeRotation.ROTATION_90, cache.current)
        assertEquals(LandscapeRotation.ROTATION_90, pipeline.cachedRotation)

        // DSU mode ignores ROTATION_270 and stays locked to ROTATION_90
        cache.updateFromSurfaceRotation(Surface.ROTATION_270, MotionOutput.DSU)
        assertEquals(LandscapeRotation.ROTATION_90, cache.current)
        assertEquals(LandscapeRotation.ROTATION_90, pipeline.cachedRotation)

        // Single dsuActive predicate: DSU selected + gyro OFF allows free rotation
        val dsuGyroOff = isDsuOrientationActive(
            motionOutput = MotionOutput.DSU,
            gyroMode = GyroMode.OFF,
            layoutOrientation = LayoutOrientation.LANDSCAPE,
            isMotionCompanion = false,
        )
        assertFalse(dsuGyroOff)
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            controllerOrientationFor(
                motionOutput = MotionOutput.DSU,
                layoutOrientation = LayoutOrientation.LANDSCAPE,
                isDsuActive = dsuGyroOff,
                isMotionCompanion = false,
            ),
        )
        cache.updateFromSurfaceRotation(Surface.ROTATION_270, isDsuActive = dsuGyroOff)
        assertEquals(LandscapeRotation.ROTATION_270, cache.current)
        assertEquals(LandscapeRotation.ROTATION_270, pipeline.cachedRotation)
    }

    @Test
    fun deactivatePipelineWithNeutral_emitsNeutralBeforeClearingOutputSink() {
        val btn = ButtonWidget(id = 1, hitShape = CircleZone(500f, 500f, 50f), buttonMask = PadButtons.A)
        val processor = MultiTouchProcessor(arrayOf(btn))
        val pipeline = MotionPadPipeline()
        val acc = io.github.adyan5786.phantompad.core.input.PcInputAccumulator()
        var releasedPc = false
        val emittedButtons = mutableListOf<Int>()
        pipeline.outputSink = PadOutputSink { b, _, _, _, _, _, _, _, _, _, _, _, _, _ ->
            emittedButtons.add(b)
        }

        assertTrue(processor.onPointerDown(1L, 500f, 500f))
        pipeline.withLock { pipeline.syncFromProcessorLocked(processor) }
        pipeline.emitSnapshotIfChanged(true)
        assertEquals(listOf(PadButtons.A), emittedButtons)

        deactivatePipelineWithNeutral(
            processor = processor,
            motionPipeline = pipeline,
            pcInputAccumulator = acc,
            onReleaseAllPcInput = { releasedPc = true },
            onPadStateChanged = { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
        )

        assertTrue(releasedPc)
        assertEquals(listOf(PadButtons.A, PadButtons.NONE), emittedButtons)
        assertEquals(null, pipeline.outputSink)
    }

    @Test
    fun layoutMotionStore_migratesLegacyGlobalSettingsAndUsesPerLayoutOverrides() {
        val mem = InMemoryMotionPrefStore()
        mem.strings[LayoutMotionStore.LEGACY_GYRO_MODE] = GyroMode.TOGGLE.name
        mem.floats[LayoutMotionStore.LEGACY_SENSITIVITY] = 1.75f
        mem.booleans[LayoutMotionStore.LEGACY_TILT_ENABLED] = true
        mem.floats[LayoutMotionStore.LEGACY_TILT_RANGE_DEG] = 30.0f
        mem.strings[LayoutMotionStore.LEGACY_MOTION_OUTPUT] = MotionOutput.STICK.name

        val store = LayoutMotionStore(mem)
        store.migrateLegacyIfNeeded()

        val sw = store.getEffective(BuiltinLayouts.SWITCH)
        val xb = store.getEffective(BuiltinLayouts.XBOX)
        assertEquals(GyroMode.TOGGLE, sw.gyroMode)
        assertEquals(1.75f, sw.sensitivityX, 0.001f)
        assertTrue(sw.tiltEnabled)
        assertEquals(30.0f, sw.tiltRangeDegrees, 0.001f)
        assertEquals(sw, xb)

        // Saving override for Switch does not alter Xbox
        store.saveOverride(BuiltinLayouts.SWITCH_ID, sw.copy(gyroMode = GyroMode.HOLD))
        assertEquals(GyroMode.HOLD, store.getEffective(BuiltinLayouts.SWITCH).gyroMode)
        assertEquals(GyroMode.TOGGLE, store.getEffective(BuiltinLayouts.XBOX).gyroMode)

        // New layout with no override falls back to layout.motion
        val customDoc = LayoutDocument(
            id = "custom_dsu",
            name = "Custom DSU",
            motion = LayoutMotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU),
        )
        val effCustom = store.getEffective(customDoc)
        assertEquals(GyroMode.ALWAYS, effCustom.gyroMode)
        assertEquals(MotionOutput.DSU, effCustom.motionOutput)

        // Migration runs only once
        mem.strings[LayoutMotionStore.LEGACY_GYRO_MODE] = GyroMode.OFF.name
        store.migrateLegacyIfNeeded()
        assertEquals(GyroMode.HOLD, store.getEffective(BuiltinLayouts.SWITCH).gyroMode)
    }

    @Test
    fun releaseHeldInputsOnDispose_emitsNeutralSnapshotWithAndWithoutPipeline() {
        val btn = ButtonWidget(id = 1, hitShape = CircleZone(500f, 500f, 50f), buttonMask = PadButtons.A)
        val stick = StickWidget(
            id = 2,
            target = StickTarget.LEFT,
            spec = StickSpec(baseCx = 200f, baseCy = 500f, baseRadius = 80f, originMode = StickOriginMode.FIXED),
            hitShape = RectZone(88f, 388f, 312f, 612f),
        )

        // Pipeline path
        val pipelineProcessor = MultiTouchProcessor(arrayOf(btn, stick))
        val pipeline = MotionPadPipeline()
        var lastButtons = -1
        var lastLeftX: Short = -1
        var lastLeftY: Short = -1
        var lastRightX: Short = -1
        var lastRightY: Short = -1
        var lastLT = -1
        var lastRT = -1
        var emitCount = 0
        pipeline.outputSink = PadOutputSink { b, lx, ly, rx, ry, lt, rt, _, _, _, _, _, _, _ ->
            lastButtons = b
            lastLeftX = lx
            lastLeftY = ly
            lastRightX = rx
            lastRightY = ry
            lastLT = lt
            lastRT = rt
            emitCount++
        }
        assertTrue(pipelineProcessor.onPointerDown(1L, 500f, 500f))
        assertTrue(pipelineProcessor.onPointerDown(2L, 260f, 500f))
        pipeline.withLock { pipeline.syncFromProcessorLocked(pipelineProcessor) }
        pipeline.emitSnapshotIfChanged(true)
        assertEquals(PadButtons.A, lastButtons)
        assertTrue(lastLeftX > 0)

        val beforeDispose = emitCount
        releaseHeldInputsOnDispose(pipelineProcessor, pipeline) { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> }
        assertEquals(beforeDispose + 1, emitCount)
        assertEquals(0, lastButtons)
        assertEquals(0.toShort(), lastLeftX)
        assertEquals(0.toShort(), lastLeftY)
        assertEquals(0.toShort(), lastRightX)
        assertEquals(0.toShort(), lastRightY)
        assertEquals(0, lastLT)
        assertEquals(0, lastRT)
        assertEquals(0, pipelineProcessor.buttons)
        assertEquals(0.toShort(), pipelineProcessor.leftX)

        // No-pipeline path
        val rawProcessor = MultiTouchProcessor(arrayOf(btn, stick))
        assertTrue(rawProcessor.onPointerDown(1L, 500f, 500f))
        assertTrue(rawProcessor.onPointerDown(2L, 260f, 500f))
        assertEquals(PadButtons.A, rawProcessor.buttons)
        assertTrue(rawProcessor.leftX > 0)
        var rawCalled = false
        releaseHeldInputsOnDispose(rawProcessor, null) { b, lx, ly, rx, ry, lt, rt, gx, gy, gz, ax, ay, az, mf ->
            rawCalled = true
            assertEquals(0, b)
            assertEquals(0.toShort(), lx)
            assertEquals(0.toShort(), ly)
            assertEquals(0.toShort(), rx)
            assertEquals(0.toShort(), ry)
            assertEquals(0, lt)
            assertEquals(0, rt)
            assertEquals(0.toShort(), gx)
            assertEquals(0.toShort(), gy)
            assertEquals(0.toShort(), gz)
            assertEquals(0.toShort(), ax)
            assertEquals(0.toShort(), ay)
            assertEquals(0.toShort(), az)
            assertEquals(0, mf)
        }
        assertTrue(rawCalled)
        assertEquals(0, rawProcessor.buttons)
        assertEquals(0.toShort(), rawProcessor.leftX)
    }

    @Test
    fun removeOverrideAndHostLayoutCleanup_clearsDeletedLayoutWithoutAffectingOthers() {
        val mem = InMemoryMotionPrefStore()
        val store = LayoutMotionStore(mem)
        val importedDoc = LayoutDocument(
            id = "custom_del",
            name = "Custom Del",
            motion = LayoutMotionConfig(gyroMode = GyroMode.ALWAYS, motionOutput = MotionOutput.DSU),
        )
        store.saveOverride(importedDoc.id, MotionConfig(gyroMode = GyroMode.HOLD, motionOutput = MotionOutput.STICK))
        store.saveOverride("other_layout", MotionConfig(gyroMode = GyroMode.TOGGLE, motionOutput = MotionOutput.STICK))
        assertEquals(GyroMode.HOLD, store.getEffective(importedDoc).gyroMode)

        store.removeOverride(importedDoc.id)
        // Re-importing same id now uses the file's motion block
        val effAfterDelete = store.getEffective(importedDoc)
        assertEquals(GyroMode.ALWAYS, effAfterDelete.gyroMode)
        assertEquals(MotionOutput.DSU, effAfterDelete.motionOutput)
        // Other layout override remains intact
        assertEquals(GyroMode.TOGGLE, store.getOverride("other_layout")?.gyroMode)

        val entries: Map<String, Any?> = mapOf(
            "last_layout_host_h1" to "custom_del",
            "last_layout_host_h2" to "custom_del",
            "last_layout_host_h3" to "other_layout",
            "last_layout_id" to "custom_del",
            "motion_override_other" to "custom_del",
        )
        val toRemove = hostLayoutPrefKeysMatching(entries, "custom_del").toSet()
        assertEquals(setOf("last_layout_host_h1", "last_layout_host_h2"), toRemove)
    }

    @Test
    fun applyPointerChange_releasesConsumedOrCancelledPointerAndIgnoresConsumedDown() {
        val processor = MultiTouchProcessor(
            arrayOf(ButtonWidget(id = 1, hitShape = CircleZone(100f, 100f, 40f), buttonMask = PadButtons.A)),
        )
        var haptics = 0

        // Already-consumed down is ignored
        assertFalse(
            applyPointerChange(
                processor = processor,
                pointerId = 1L,
                x = 100f,
                y = 100f,
                wasPressed = false,
                isPressed = true,
                isConsumed = true,
                canvasWidth = 1000f,
                canvasHeight = 500f,
                edgeGuard = EdgeGuard.ZERO,
                onPressHaptic = { haptics++ },
            ),
        )
        assertEquals(PadButtons.NONE, processor.buttons)
        assertEquals(0, haptics)

        // Normal press latches A
        assertTrue(
            applyPointerChange(
                processor = processor,
                pointerId = 1L,
                x = 100f,
                y = 100f,
                wasPressed = false,
                isPressed = true,
                isConsumed = false,
                canvasWidth = 1000f,
                canvasHeight = 500f,
                edgeGuard = EdgeGuard.ZERO,
                onPressHaptic = { haptics++ },
            ),
        )
        assertEquals(PadButtons.A, processor.buttons)
        assertEquals(1, haptics)

        // Pointer consumed/stolen while still pressed releases it cleanly
        assertTrue(
            applyPointerChange(
                processor = processor,
                pointerId = 1L,
                x = 100f,
                y = 100f,
                wasPressed = true,
                isPressed = true,
                isConsumed = true,
                canvasWidth = 1000f,
                canvasHeight = 500f,
                edgeGuard = EdgeGuard.ZERO,
                onPressHaptic = { haptics++ },
            ),
        )
        assertEquals(PadButtons.NONE, processor.buttons)

        // Press again and release via ACTION_CANCEL style event (wasPressed=true, isPressed=false)
        assertTrue(
            applyPointerChange(
                processor = processor,
                pointerId = 2L,
                x = 100f,
                y = 100f,
                wasPressed = false,
                isPressed = true,
                isConsumed = false,
                canvasWidth = 1000f,
                canvasHeight = 500f,
                edgeGuard = EdgeGuard.ZERO,
                onPressHaptic = { haptics++ },
            ),
        )
        assertEquals(PadButtons.A, processor.buttons)
        assertTrue(
            applyPointerChange(
                processor = processor,
                pointerId = 2L,
                x = 100f,
                y = 100f,
                wasPressed = true,
                isPressed = false,
                isConsumed = false,
                canvasWidth = 1000f,
                canvasHeight = 500f,
                edgeGuard = EdgeGuard.ZERO,
                onPressHaptic = { haptics++ },
            ),
        )
        assertEquals(PadButtons.NONE, processor.buttons)
    }

    private class InMemoryMotionPrefStore : MotionPrefStore {
        val strings = mutableMapOf<String, String>()
        val floats = mutableMapOf<String, Float>()
        val booleans = mutableMapOf<String, Boolean>()

        override fun getString(key: String, default: String?): String? = strings[key] ?: default
        override fun getFloat(key: String, default: Float): Float = floats[key] ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = booleans[key] ?: default
        override fun contains(key: String): Boolean = key in strings || key in floats || key in booleans
        override fun putString(key: String, value: String) {
            strings[key] = value
        }
        override fun putBoolean(key: String, value: Boolean) {
            booleans[key] = value
        }
        override fun remove(key: String) {
            strings.remove(key)
            floats.remove(key)
            booleans.remove(key)
        }
    }
}
