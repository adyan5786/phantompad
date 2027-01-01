package io.github.adyan5786.phantompad.ui

import android.content.pm.ActivityInfo
import android.view.KeyEvent
import io.github.adyan5786.phantompad.ControllerKeyDispatch
import io.github.adyan5786.phantompad.core.discovery.HostIdHash
import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.MotionPadPipeline
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.ProtocolConstants
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import io.github.adyan5786.phantompad.motion.CompanionMotionState
import io.github.adyan5786.phantompad.motion.LayoutMotionStore
import io.github.adyan5786.phantompad.motion.MotionPrefStore
import io.github.adyan5786.phantompad.motion.companionDefaultMotionConfig
import io.github.adyan5786.phantompad.resolveControllerKeyDispatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionCompanionTests {

    private class InMemoryMotionPrefStore : MotionPrefStore {
        private val strings = mutableMapOf<String, String>()
        private val floats = mutableMapOf<String, Float>()
        private val booleans = mutableMapOf<String, Boolean>()

        override fun getString(key: String, default: String?): String? = strings[key] ?: default
        override fun getFloat(key: String, default: Float): Float = floats[key] ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = booleans[key] ?: default
        override fun contains(key: String): Boolean =
            key in strings || key in floats || key in booleans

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

    @Test
    fun connectTabShowsMotionCompanionButtonOnlyWhenPaired() {
        val unpaired = resolveConnectTabState(pairedHosts = emptyList(), hostInput = "")
        assertFalse(unpaired.showMotionCompanionButton)

        val pubKey = ByteArray(32) { 1 }
        val pairedHost = PairedHostRecord(
            hostId = HostIdHash.hexFromPublicKey(pubKey),
            name = "Gaming PC",
            publicKey = pubKey,
            lastAddresses = mapOf(LinkKind.WIFI to "192.168.1.20:45821"),
        )
        val paired = resolveConnectTabState(
            pairedHosts = listOf(pairedHost),
            hostInput = "192.168.1.20:45821",
        )
        assertTrue(paired.showMotionCompanionButton)
    }

    @Test
    fun companionModeDoesNotOverwriteSavedLayoutMotionOverrides() {
        val prefStore = InMemoryMotionPrefStore()
        val motionStore = LayoutMotionStore(prefStore)
        val normalLayout = BuiltinLayouts.SWITCH
        val customSaved = MotionConfig.OFF.copy(
            motionOutput = MotionOutput.STICK,
            gyroMode = GyroMode.ALWAYS,
            sensitivityX = 1.75f,
            sensitivityY = 1.75f,
        )
        motionStore.saveOverride(normalLayout.id, customSaved)

        val state = CompanionMotionState(motionStore, normalLayout)
        assertEquals(customSaved, state.motionConfig)

        val companionCfg = state.enterMotionCompanion(hasGyro = true, hasTilt = true)
        assertTrue(state.isMotionCompanionMode)
        assertEquals(MotionOutput.DSU, companionCfg.motionOutput)
        assertEquals(GyroMode.ALWAYS, companionCfg.gyroMode)

        // Switching to Sticks inside Companion must not touch normalLayout's saved override
        val sticksInCompanion = MotionConfig.OFF.copy(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.ALWAYS)
        state.updateConfig(sticksInCompanion)
        assertEquals(customSaved, motionStore.getOverride(normalLayout.id))

        // Exiting restores normalLayout's saved config intact
        val restored = state.exitMotionCompanion()
        assertFalse(state.isMotionCompanionMode)
        assertEquals(customSaved, restored)
        assertEquals(customSaved, motionStore.getOverride(normalLayout.id))

        // Even if layout had no override, entering/changing in Companion creates no override
        val portrait = BuiltinLayouts.MEDIA_MOUSE
        state.selectActiveLayout(portrait)
        assertNull(motionStore.getOverride(portrait.id))
        state.enterMotionCompanion(hasGyro = true, hasTilt = true)
        assertEquals(MotionOutput.DSU, state.motionConfig.motionOutput)
        state.updateConfig(MotionConfig.OFF.copy(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.ALWAYS))
        assertNull(motionStore.getOverride(portrait.id))
        state.exitMotionCompanion()
        assertNull(motionStore.getOverride(portrait.id))
    }

    @Test
    fun companionDefaultMotionConfigFallsBackWhenNoGyro() {
        val withGyro = companionDefaultMotionConfig(hasGyro = true, hasTilt = true)
        assertEquals(MotionOutput.DSU, withGyro.motionOutput)
        assertEquals(GyroMode.ALWAYS, withGyro.gyroMode)

        val tiltOnly = companionDefaultMotionConfig(hasGyro = false, hasTilt = true)
        assertEquals(MotionOutput.STICK, tiltOnly.motionOutput)
        assertTrue(tiltOnly.tiltEnabled)
        assertEquals(GyroMode.OFF, tiltOnly.gyroMode)

        val none = companionDefaultMotionConfig(hasGyro = false, hasTilt = false)
        assertEquals(MotionConfig.OFF, none)
    }

    @Test
    fun enteringCompanionReleasesHeldPadStateAndKeepsLiveDsuMotion() {
        val widgetLayout = ControllerWidgetLayout.fromDocument(
            document = BuiltinLayouts.SWITCH,
            safeBounds = RectZone(0f, 0f, 1920f, 1080f),
        )
        val processor = MultiTouchProcessor(widgetLayout.widgets)
        val pipeline = MotionPadPipeline()
        pipeline.setConfig(companionDefaultMotionConfig(hasGyro = true, hasTilt = true))

        // Simulate a held touch button before entering Companion mode
        val buttonVisual = widgetLayout.visuals.first { it.buttonMask != PadButtons.NONE }
        val center = when (val s = buttonVisual.shape) {
            is RectZone -> (s.left + s.right) * 0.5f to (s.top + s.bottom) * 0.5f
            is CircleZone -> s.cx to s.cy
        }
        assertTrue(processor.onPointerDown(1L, center.first, center.second))
        pipeline.withLock { pipeline.syncFromProcessorLocked(processor) }

        var lastButtons = -1
        var lastMotionFlags = 0
        var lastGyroX: Short = 0
        pipeline.outputSink = io.github.adyan5786.phantompad.core.motion.PadOutputSink {
            b, _, _, _, _, _, _, gx, _, _, _, _, _, mf ->
            lastButtons = b
            lastGyroX = gx
            lastMotionFlags = mf
        }

        // Entering Companion calls releaseHeldInputsOnDispose -> strictly neutral pad inputs
        releaseHeldInputsOnDispose(processor, pipeline) { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> }
        assertEquals(0, processor.buttons)
        assertEquals(0, lastButtons)
        val snap = pipeline.snapshotPadState()
        assertEquals(0, snap.buttons)
        assertEquals(0.toShort(), snap.leftX)
        assertEquals(0.toShort(), snap.leftY)
        assertEquals(0.toShort(), snap.rightX)
        assertEquals(0.toShort(), snap.rightY)
        assertEquals(0, snap.leftTrigger)
        assertEquals(0, snap.rightTrigger)

        // Live DSU gyro sample still flows while pad state remains neutral
        pipeline.onGyro(0.5f, 0f, 0f, 1_000_000L)
        assertEquals(0, lastButtons)
        assertTrue(lastGyroX != 0.toShort())
        assertTrue((lastMotionFlags and ProtocolConstants.MOTION_FLAG_VALID) != 0)
    }

    @Test
    fun companionLocksUsbRightLandscapeEvenIfSavedLayoutIsPortrait() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            controllerOrientationFor(
                motionOutput = MotionOutput.DSU,
                layoutOrientation = BuiltinLayouts.MEDIA_MOUSE.orientation,
                isDsuActive = true,
                isMotionCompanion = true,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            controllerOrientationFor(
                motionOutput = MotionOutput.STICK,
                layoutOrientation = BuiltinLayouts.MEDIA_MOUSE.orientation,
                isDsuActive = false,
                isMotionCompanion = true,
            ),
        )
    }

    @Test
    fun hardwareKeyBindingsAreSuppressedInMotionCompanion() {
        val bindings = listOf(
            HardwareKeyBinding(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                label = "Vol+",
                action = LayoutAction.GamepadButton(GamepadButtonId.A),
            ),
        )
        val normalDispatch = resolveControllerKeyDispatch(
            androidKeyCode = KeyEvent.KEYCODE_VOLUME_UP,
            androidAction = KeyEvent.ACTION_DOWN,
            repeatCount = 0,
            activeBindings = bindings,
            isConnected = true,
            isControllerActive = true,
            isMotionCompanion = false,
        )
        assertTrue(normalDispatch is ControllerKeyDispatch.LayoutBinding)

        val companionDispatch = resolveControllerKeyDispatch(
            androidKeyCode = KeyEvent.KEYCODE_VOLUME_UP,
            androidAction = KeyEvent.ACTION_DOWN,
            repeatCount = 0,
            activeBindings = bindings,
            isConnected = true,
            isControllerActive = true,
            isMotionCompanion = true,
        )
        assertEquals(ControllerKeyDispatch.PassThrough, companionDispatch)
    }

    @Test
    fun autoDimDefaultsTo30sInCompanionWhenGlobalSettingIsOff() {
        assertEquals(
            AutoDimTimeout.SEC_30,
            effectiveAutoDimTimeout(
                userTimeout = AutoDimTimeout.OFF,
                userExplicitlySet = false,
                isMotionCompanion = true,
            ),
        )
        assertEquals(
            AutoDimTimeout.SEC_30,
            effectiveAutoDimTimeout(
                userTimeout = AutoDimTimeout.OFF,
                userExplicitlySet = true,
                isMotionCompanion = true,
            ),
        )
        assertEquals(
            AutoDimTimeout.MIN_2,
            effectiveAutoDimTimeout(
                userTimeout = AutoDimTimeout.MIN_2,
                userExplicitlySet = true,
                isMotionCompanion = true,
            ),
        )
        assertEquals(
            AutoDimTimeout.OFF,
            effectiveAutoDimTimeout(
                userTimeout = AutoDimTimeout.OFF,
                userExplicitlySet = false,
                isMotionCompanion = false,
            ),
        )
    }

    @Test
    fun menuPillCentersInSafeBoundsWithAsymmetricCutouts() {
        val canvasWidth = 2340f
        // Cutout on left (S21 FE USB-right landscape): left=100, right=0
        val leftCutoutBounds = RectZone(left = 100f, top = 0f, right = 2340f, bottom = 1080f)
        assertEquals(50f, menuPillHorizontalShiftPx(leftCutoutBounds, canvasWidth), 0.01f)

        // Cutout on right: left=0, right=120
        val rightCutoutBounds = RectZone(left = 0f, top = 0f, right = 2220f, bottom = 1080f)
        assertEquals(-60f, menuPillHorizontalShiftPx(rightCutoutBounds, canvasWidth), 0.01f)

        // Symmetric / no cutout
        val fullBounds = RectZone(left = 0f, top = 0f, right = canvasWidth, bottom = 1080f)
        assertEquals(0f, menuPillHorizontalShiftPx(fullBounds, canvasWidth), 0.01f)

        // Degenerate canvas width
        assertEquals(0f, menuPillHorizontalShiftPx(fullBounds, 0f), 0.01f)
    }

    @Test
    fun companionModeLabelsMatchSpec() {
        assertEquals(
            "Native motion (DSU / PS4)",
            motionCompanionModeLabel(MotionConfig.OFF.copy(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.ALWAYS)),
        )
        assertEquals(
            "Controller sticks",
            motionCompanionModeLabel(MotionConfig.OFF.copy(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.ALWAYS)),
        )
        assertEquals(
            "Motion off",
            motionCompanionModeLabel(MotionConfig.OFF),
        )
    }

    @Test
    fun companionDsuScreenDotMatchesPcVisualizerDirections() {
        // Flat (0, 0) -> center (0, 0)
        assertEquals(0f, companionDsuScreenX(0f), 0.001f)
        assertEquals(0f, companionDsuScreenY(0f), 0.001f)
        // Tilt right (outX=+0.5, outY=0) -> right (+0.5, 0)
        assertEquals(0.5f, companionDsuScreenX(0.5f), 0.001f)
        assertEquals(0f, companionDsuScreenY(0f), 0.001f)
        // Tilt left (outX=-0.5, outY=0) -> left (-0.5, 0)
        assertEquals(-0.5f, companionDsuScreenX(-0.5f), 0.001f)
        // Pitch up (outX=0, outY=+0.5) -> TOP on screen (negative Canvas Y)
        assertEquals(-0.5f, companionDsuScreenY(0.5f), 0.001f)
        // Pitch down (outX=0, outY=-0.5) -> BOTTOM on screen (positive Canvas Y)
        assertEquals(0.5f, companionDsuScreenY(-0.5f), 0.001f)
        // Combined top-left (ax=+0.5g, ay=-0.5g -> outX=-0.5, outY=+0.5) -> PC top-left, Phone top-left
        assertEquals(-0.5f, companionDsuScreenX(-0.5f), 0.001f)
        assertEquals(-0.5f, companionDsuScreenY(0.5f), 0.001f)
        // Clamping
        assertEquals(1f, companionDsuScreenX(2f), 0.001f)
        assertEquals(-1f, companionDsuScreenY(2f), 0.001f)
    }

    @Test
    fun companionUsesEmptyProcessorWidgetsSoHoldSwitchesCannotSuppressMotion() {
        val layoutWithSwitches = io.github.adyan5786.phantompad.core.layout.LayoutDocument(
            id = "with_switches",
            name = "With Switches",
            widgets = listOf(
                io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                    id = "gyro_hold",
                    type = io.github.adyan5786.phantompad.core.layout.WidgetType.BUTTON,
                    x = 0.1f,
                    y = 0.1f,
                    w = 0.15f,
                    h = 0.12f,
                    label = "GYRO",
                    action = LayoutAction.MotionSwitch,
                    buttonOptions = io.github.adyan5786.phantompad.core.layout.ButtonOptions(
                        mode = io.github.adyan5786.phantompad.core.layout.ButtonInputMode.HOLD,
                    ),
                ),
                io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                    id = "tilt_hold",
                    type = io.github.adyan5786.phantompad.core.layout.WidgetType.BUTTON,
                    x = 0.3f,
                    y = 0.1f,
                    w = 0.15f,
                    h = 0.12f,
                    label = "TILT",
                    action = LayoutAction.TiltSwitch,
                    buttonOptions = io.github.adyan5786.phantompad.core.layout.ButtonOptions(
                        mode = io.github.adyan5786.phantompad.core.layout.ButtonInputMode.HOLD,
                    ),
                ),
            ),
        )
        val widgetLayout = ControllerWidgetLayout.fromDocument(
            document = layoutWithSwitches,
            safeBounds = RectZone(0f, 0f, 1920f, 1080f),
        )
        assertEquals(2, processorWidgetsFor(widgetLayout, isMotionCompanion = false).size)
        val companionWidgets = processorWidgetsFor(widgetLayout, isMotionCompanion = true)
        assertEquals(0, companionWidgets.size)

        val pipeline = MotionPadPipeline()
        pipeline.setConfig(
            MotionConfig(
                motionOutput = MotionOutput.STICK,
                gyroMode = GyroMode.HOLD,
                tiltEnabled = true,
            ),
        )
        val processor = MultiTouchProcessor(
            widgets = companionWidgets,
            gyroMapper = pipeline.gyroMapper,
            tiltMapper = pipeline.tiltMapper,
        )
        assertTrue(processor.isGyroActive)
        assertTrue(processor.isTiltActive)
        assertFalse(pipeline.gyroMapper.hasGyroWidget)
        assertFalse(pipeline.tiltMapper.hasTiltWidget)
    }
}
