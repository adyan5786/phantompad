package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.layout.ButtonInputMode
import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist
import io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutCodec
import io.github.adyan5786.phantompad.core.layout.LayoutDecodeResult
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutEncodeResult
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.WidgetVisibilitySpec
import io.github.adyan5786.phantompad.core.layout.editor.EditorCommand
import io.github.adyan5786.phantompad.core.layout.editor.EditorResult
import io.github.adyan5786.phantompad.core.layout.editor.LayoutEditor
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.MotionPadPipeline
import io.github.adyan5786.phantompad.core.motion.TiltSteerMapper
import io.github.adyan5786.phantompad.core.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class TiltSwitchAndOledShiftTests {

    private fun tiltConfig(output: MotionOutput = MotionOutput.STICK, enabled: Boolean = true): MotionConfig =
        MotionConfig(
            tiltEnabled = enabled,
            tiltRangeDegrees = 35f,
            tiltDeadzone = 0f,
            tiltSmoothing = 0f,
            motionOutput = output,
        )

    private fun feedRollGravity(mapper: TiltSteerMapper, rollDeg: Float, tsNs: Long) {
        val rad = Math.toRadians(rollDeg.toDouble())
        val gx = 9.81f * kotlin.math.cos(rad).toFloat()
        val gy = 9.81f * sin(rad).toFloat()
        mapper.onGravity(gx, gy, 0f, tsNs)
    }

    @Test
    fun visibilityConditionTiltEnabledMatchesStickOnly() {
        val condTrue = WidgetVisibilityCondition(tiltEnabled = true)
        val condFalse = WidgetVisibilityCondition(tiltEnabled = false)

        assertTrue(condTrue.matches(tiltConfig(MotionOutput.STICK, enabled = true)))
        assertFalse(condTrue.matches(tiltConfig(MotionOutput.STICK, enabled = false)))
        assertFalse(condTrue.matches(tiltConfig(MotionOutput.DSU, enabled = true)))
        assertFalse(condTrue.matches(tiltConfig(MotionOutput.DSU, enabled = false)))

        assertTrue(condFalse.matches(tiltConfig(MotionOutput.STICK, enabled = false)))
        assertFalse(condFalse.matches(tiltConfig(MotionOutput.STICK, enabled = true)))
        assertFalse(condFalse.matches(tiltConfig(MotionOutput.DSU, enabled = false)))
        assertFalse(condFalse.matches(tiltConfig(MotionOutput.DSU, enabled = true)))
    }

    @Test
    fun tiltSwitchValidationRoundTripAndEditorCompatibility() {
        val codec = LayoutCodec()
        val validDoc = LayoutDocument(
            id = "tilt_test",
            name = "Tilt Test",
            widgets = listOf(
                LayoutWidget(
                    id = "tilt_btn",
                    type = WidgetType.BUTTON,
                    x = 0.4f,
                    y = 0.4f,
                    w = 0.14f,
                    h = 0.12f,
                    label = "TILT",
                    action = LayoutAction.TiltSwitch,
                    buttonOptions = ButtonOptions(mode = ButtonInputMode.TOGGLE),
                    visibleWhen = WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, tiltEnabled = true),
                ),
            ),
        )
        assertTrue(LayoutValidator.validate(validDoc).isValid)

        val encoded = codec.encode(validDoc)
        assertTrue(encoded is LayoutEncodeResult.Success)
        val decoded = codec.decode((encoded as LayoutEncodeResult.Success).json)
        assertTrue(decoded is LayoutDecodeResult.Success)
        val roundTripped = (decoded as LayoutDecodeResult.Success).document
        assertEquals(LayoutAction.TiltSwitch, roundTripped.widgets[0].action)
        assertEquals(true, roundTripped.widgets[0].visibleWhen?.tiltEnabled)

        // Reject TiltSwitch on TRIGGER, STICK, DPAD, TOUCHPAD, hardwareBindings
        val badWidgets = listOf(
            LayoutWidget("t", WidgetType.TRIGGER, 0.1f, 0.1f, 0.1f, 0.1f, action = LayoutAction.TiltSwitch),
            LayoutWidget(
                "s",
                WidgetType.STICK,
                0.1f,
                0.1f,
                0.2f,
                0.2f,
                action = LayoutAction.TiltSwitch,
                stickOptions = StickOptions(target = StickTarget.LEFT),
            ),
            LayoutWidget("d", WidgetType.DPAD, 0.1f, 0.1f, 0.2f, 0.2f, action = LayoutAction.TiltSwitch),
            LayoutWidget("tp", WidgetType.TOUCHPAD, 0.1f, 0.1f, 0.2f, 0.2f, action = LayoutAction.TiltSwitch),
        )
        for (bw in badWidgets) {
            val res = LayoutValidator.validate(LayoutDocument(id = "bad", name = "Bad", widgets = listOf(bw)))
            assertFalse("Expected ${bw.type} with TiltSwitch to fail validation", res.isValid)
        }

        val badHw = LayoutDocument(
            id = "bad_hw",
            name = "Bad HW",
            hardwareBindings = listOf(
                HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_UP, "Vol Up", LayoutAction.TiltSwitch),
            ),
        )
        assertFalse(LayoutValidator.validate(badHw).isValid)

        // Editor SetAction compatibility
        val editorDoc = LayoutDocument(
            id = "ed",
            name = "Editor",
            widgets = listOf(
                LayoutWidget("btn", WidgetType.BUTTON, 0.1f, 0.1f, 0.1f, 0.1f, action = LayoutAction.GamepadButton(GamepadButtonId.A)),
                LayoutWidget("trg", WidgetType.TRIGGER, 0.3f, 0.1f, 0.1f, 0.1f, action = LayoutAction.Trigger(TriggerTarget.LEFT)),
                LayoutWidget("stk", WidgetType.STICK, 0.5f, 0.1f, 0.2f, 0.2f, stickOptions = StickOptions(target = StickTarget.LEFT)),
                LayoutWidget("dpd", WidgetType.DPAD, 0.1f, 0.5f, 0.2f, 0.2f),
                LayoutWidget("tpd", WidgetType.TOUCHPAD, 0.5f, 0.5f, 0.2f, 0.2f),
            ),
        )
        val initial = LayoutEditor.createInitialState(editorDoc)
        assertTrue(LayoutEditor.apply(initial, EditorCommand.SetAction("btn", LayoutAction.TiltSwitch)) is EditorResult.Accepted)
        for (id in listOf("trg", "stk", "dpd", "tpd")) {
            assertTrue(
                "Editor should reject TiltSwitch on $id",
                LayoutEditor.apply(initial, EditorCommand.SetAction(id, LayoutAction.TiltSwitch)) is EditorResult.Rejected,
            )
        }
    }

    @Test
    fun layoutsWithoutTiltSwitchKeepTiltAlwaysEnabledInStickMode() {
        val tiltMapper = TiltSteerMapper(tiltConfig(MotionOutput.STICK, enabled = true))
        val widgets = arrayOf<InputWidget>(
            ButtonWidget(id = 1, hitShape = RectZone(0f, 0f, 100f, 100f), buttonMask = 1),
        )
        val processor = MultiTouchProcessor(widgets, tiltMapper = tiltMapper)
        assertFalse(tiltMapper.hasTiltWidget)
        assertTrue(processor.isTiltActive)

        feedRollGravity(tiltMapper, 20f, 100_000_000L)
        assertNotEquals(0.toShort(), tiltMapper.axisValue)

        // DSU mode disables tilt even without TiltSwitch widget
        tiltMapper.config = tiltConfig(MotionOutput.DSU, enabled = true)
        assertFalse(processor.isTiltActive)
        assertEquals(0.toShort(), tiltMapper.axisValue)
    }

    @Test
    fun toggleTiltSwitchStartsActivePausesToZeroAndResetsCleanly() {
        val tiltMapper = TiltSteerMapper(tiltConfig(MotionOutput.STICK, enabled = true))
        val pipeline = MotionPadPipeline(tiltMapper = tiltMapper)
        val rect = RectZone(10f, 10f, 110f, 60f)
        val widgets = arrayOf<InputWidget>(
            ButtonWidget(id = 1, hitShape = rect, buttonMask = 0, isTiltControl = true, isToggle = true),
        )
        val visual = WidgetVisual(widgetId = 1, kind = WidgetVisualKind.BUTTON_RECT, shape = rect, label = "TILT", isTiltControl = true)
        val processor = MultiTouchProcessor(widgets, tiltMapper = tiltMapper)

        assertTrue(processor.isTiltActive)
        assertTrue(pipeline.isTiltActive)
        assertTrue(processor.isWidgetPressed(0))
        assertEquals(WidgetColorRole.ACCENT, processor.widgetColorRole(visual))
        assertEquals("TILT ON", processor.widgetDisplayLabel(visual))

        feedRollGravity(tiltMapper, 20f, 100_000_000L)
        assertNotEquals(0.toShort(), tiltMapper.axisValue)

        val v0 = processor.visualStateVersion
        processor.onPointerDown(1L, 50f, 30f)
        processor.onPointerUp(1L)

        assertFalse(processor.isTiltActive)
        assertFalse(pipeline.isTiltActive)
        assertFalse(processor.isWidgetPressed(0))
        assertEquals(WidgetColorRole.NEUTRAL, processor.widgetColorRole(visual))
        assertEquals("TILT OFF", processor.widgetDisplayLabel(visual))
        assertEquals(0.toShort(), tiltMapper.axisValue)
        assertTrue(processor.visualStateVersion > v0)

        // While paused, incoming gravity does not produce tilt output
        feedRollGravity(tiltMapper, 25f, 150_000_000L)
        assertEquals(0.toShort(), tiltMapper.axisValue)

        // resetAll() restores clean initial active state for TOGGLE
        processor.resetAll()
        assertTrue(processor.isTiltActive)
        assertTrue(processor.isWidgetPressed(0))
    }

    @Test
    fun holdTiltSwitchActivatesOnlyWhileHeldAndZerosOnRelease() {
        val tiltMapper = TiltSteerMapper(tiltConfig(MotionOutput.STICK, enabled = true))
        val rect = RectZone(10f, 10f, 110f, 60f)
        val widgets = arrayOf<InputWidget>(
            ButtonWidget(id = 1, hitShape = rect, buttonMask = 0, isTiltControl = true, isToggle = false),
        )
        val processor = MultiTouchProcessor(widgets, tiltMapper = tiltMapper)

        assertFalse(processor.isTiltActive)
        feedRollGravity(tiltMapper, 20f, 100_000_000L)
        assertEquals(0.toShort(), tiltMapper.axisValue)

        processor.onPointerDown(1L, 50f, 30f)
        assertTrue(processor.isTiltActive)
        feedRollGravity(tiltMapper, 20f, 120_000_000L)
        assertNotEquals(0.toShort(), tiltMapper.axisValue)

        processor.onPointerUp(1L)
        assertFalse(processor.isTiltActive)
        assertEquals(0.toShort(), tiltMapper.axisValue)

        // resetAll() while held releases tilt cleanly
        processor.onPointerDown(2L, 50f, 30f)
        assertTrue(processor.isTiltActive)
        processor.resetAll()
        assertFalse(processor.isTiltActive)
        assertEquals(0.toShort(), tiltMapper.axisValue)
    }

    @Test
    fun oledBurnInShiftCyclesDeterministicallyInRangeAndZeroAlloc() {
        val expected = listOf(
            0 to -2,
            1 to -1,
            2 to 0,
            1 to 1,
            0 to 2,
            -1 to 1,
            -2 to 0,
            -1 to -1,
        )
        for (i in expected.indices) {
            val tMs = i * OledBurnInShift.STEP_INTERVAL_MS
            assertEquals(i, OledBurnInShift.stepIndex(tMs))
            assertEquals(expected[i].first, OledBurnInShift.offsetX(tMs))
            assertEquals(expected[i].second, OledBurnInShift.offsetY(tMs))
            assertTrue(OledBurnInShift.offsetX(tMs) in -2..2)
            assertTrue(OledBurnInShift.offsetY(tMs) in -2..2)
        }
        // Negative / wrap checks
        assertEquals(0, OledBurnInShift.stepIndex(-5_000L))
        assertEquals(0, OledBurnInShift.stepIndex(OledBurnInShift.STEP_INTERVAL_MS * OledBurnInShift.STEP_COUNT))

        val clock = FakeClock()
        val startNs = clock.nowNs()
        clock.advanceMs(OledBurnInShift.STEP_INTERVAL_MS * 2)
        assertEquals(2, OledBurnInShift.offsetX(clock, startNs))
        assertEquals(0, OledBurnInShift.offsetY(clock, startNs))

        val shiftAlloc = AllocationProbe.minAllocatedBytes {
            var acc = 0
            for (step in 0 until 16) {
                val ms = step * OledBurnInShift.STEP_INTERVAL_MS
                acc += OledBurnInShift.offsetX(ms) + OledBurnInShift.offsetY(ms)
            }
            if (acc == 999) error("unreachable")
        }
        assertEquals("OledBurnInShift must not allocate", 0L, shiftAlloc)

        val tiltMapper = TiltSteerMapper(tiltConfig(MotionOutput.STICK, enabled = true))
        val rect = RectZone(10f, 10f, 110f, 60f)
        val processor = MultiTouchProcessor(
            arrayOf(ButtonWidget(id = 1, hitShape = rect, buttonMask = 0, isTiltControl = true, isToggle = true)),
            tiltMapper = tiltMapper,
        )
        val tiltAlloc = AllocationProbe.minAllocatedBytes {
            processor.onPointerDown(1L, 50f, 30f)
            processor.onPointerUp(1L)
            if (processor.isTiltActive) error("unreachable")
            processor.onPointerDown(1L, 50f, 30f)
            processor.onPointerUp(1L)
        }
        assertEquals("TiltSwitch toggle hot path must not allocate", 0L, tiltAlloc)
    }
}
