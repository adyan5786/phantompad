package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ResponseCurve
import io.github.adyan5786.phantompad.core.input.ResponseCurveType
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.OneEuroFilterParams
import io.github.adyan5786.phantompad.core.motion.TiltAxis
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.motion.YawSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutCodecAndValidationTests {
    private val codec = LayoutCodec()

    private fun sampleDocument(): LayoutDocument = LayoutDocument(
        schemaVersion = 1,
        id = "fps_pro.v1-default",
        name = "FPS Pro",
        description = "Layout with gyro aim, trigger slider, and macro.",
        author = "PhantomPad",
        orientation = LayoutOrientation.LANDSCAPE,
        macros = listOf(
            MacroDefinition(
                id = "m_reload_cancel",
                name = "Reload Cancel",
                mode = MacroMode.ONCE,
                repeatRateHz = 12.0f,
                steps = listOf(
                    MacroStep(MacroStepType.PRESS, button = GamepadButtonId.X, durationMs = 40),
                    MacroStep(MacroStepType.WAIT, durationMs = 120),
                    MacroStep(MacroStepType.RELEASE, button = GamepadButtonId.X, durationMs = 0),
                ),
            ),
        ),
        motion = LayoutMotionConfig(
            gyroMode = GyroMode.HOLD,
            sensitivityX = 1.4f,
            sensitivityY = 1.1f,
            deadzone = 0.03f,
            smoothing = 0.30f,
            yawSpace = YawSpace.LOCAL,
            tiltEnabled = true,
            tiltRangeDegrees = 50.0f,
            tiltAxis = TiltAxis.PITCH,
            tiltTargetAxis = TiltOutputAxis.RIGHT_X,
            tiltCenterDegrees = -5.0f,
            tiltDeadzone = 0.05f,
            accelerationCurve = ResponseCurveSpec(ResponseCurveType.EXPO, 1.5f),
            tiltCurve = ResponseCurveSpec(ResponseCurveType.EXPO, 1.2f),
            tiltSmoothing = 0.40f,
            fullScaleRadPerSec = 3.0f,
            motionOutput = MotionOutput.DSU,
        ),
        widgets = listOf(
            LayoutWidget(
                id = "ls",
                type = WidgetType.STICK,
                x = 0.08f,
                y = 0.35f,
                w = 0.18f,
                h = 0.32f,
                label = "LS",
                iconId = "stick_left",
                opacity = 0.85f,
                colorToken = "surface_primary",
                hitPadding = 0.02f,
                stickOptions = StickOptions(
                    target = StickTarget.LEFT,
                    originMode = StickOriginMode.FLOATING,
                    touchZone = NormalizedRect(0.02f, 0.25f, 0.35f, 0.65f),
                    travelRadius = 0.10f,
                    deadzone = 0.12f,
                    curve = ResponseCurveSpec(ResponseCurveType.EXPO, 1.4f),
                    outerClamp = 0.95f,
                ),
            ),
            LayoutWidget(
                id = "lt",
                type = WidgetType.TRIGGER,
                x = 0.05f,
                y = 0.05f,
                w = 0.12f,
                h = 0.20f,
                label = "LT",
                action = LayoutAction.Trigger(TriggerTarget.LEFT),
                triggerOptions = TriggerOptions(
                    mode = TriggerMode.SLIDER,
                    axis = SliderAxis.VERTICAL_DOWN,
                    deadzone = 0.05f,
                ),
            ),
            LayoutWidget(
                id = "btn_a",
                type = WidgetType.BUTTON,
                x = 0.80f,
                y = 0.60f,
                w = 0.10f,
                h = 0.18f,
                label = "A",
                action = LayoutAction.GamepadButton(GamepadButtonId.A, chord = listOf(GamepadButtonId.LB)),
                buttonOptions = ButtonOptions(mode = ButtonInputMode.TOGGLE),
                visibleWhen = WidgetVisibilitySpec(
                    motionOutput = MotionOutput.DSU,
                    gyroModes = listOf(GyroMode.HOLD, GyroMode.TOGGLE),
                    motionActive = true,
                ),
            ),
            LayoutWidget(
                id = "btn_gyro",
                type = WidgetType.BUTTON,
                x = 0.44f,
                y = 0.28f,
                w = 0.12f,
                h = 0.10f,
                label = "GYRO",
                action = LayoutAction.MotionSwitch,
                visibleWhen = WidgetVisibilitySpec(gyroModes = listOf(GyroMode.TOGGLE, GyroMode.HOLD)),
            ),
            LayoutWidget(
                id = "btn_recenter",
                type = WidgetType.BUTTON,
                x = 0.45f,
                y = 0.48f,
                w = 0.10f,
                h = 0.10f,
                label = "RECENTER",
                action = LayoutAction.Recenter,
                visibleWhen = WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, motionActive = true),
            ),
            LayoutWidget(
                id = "dpad",
                type = WidgetType.DPAD,
                x = 0.22f,
                y = 0.60f,
                w = 0.15f,
                h = 0.26f,
                dpadOptions = DpadOptions(
                    deadzoneRatio = 0.22f,
                    angularHysteresisDeg = 8.0f,
                    radialHysteresisRatio = 0.18f,
                ),
            ),
            LayoutWidget(
                id = "btn_macro",
                type = WidgetType.BUTTON,
                x = 0.65f,
                y = 0.10f,
                w = 0.10f,
                h = 0.12f,
                label = "M1",
                action = LayoutAction.Macro("m_reload_cancel"),
            ),
            LayoutWidget(
                id = "btn_axis",
                type = WidgetType.BUTTON,
                x = 0.50f,
                y = 0.10f,
                w = 0.10f,
                h = 0.12f,
                label = "AX",
                action = LayoutAction.GamepadAxis(TiltOutputAxis.LEFT_Y, value = -0.75f),
            ),
        ),
    )

    @Test
    fun roundTripPreservesAllFieldsAndNeverSerializesFilterParams() {
        val doc = sampleDocument()
        val encoded = codec.encode(doc) as LayoutEncodeResult.Success
        assertTrue(encoded.warnings.isEmpty())
        assertFalse(encoded.json.contains("filterParams"))
        assertFalse(encoded.json.contains("tiltFilterParams"))

        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertTrue(decoded.warnings.isEmpty())
        assertEquals(doc, decoded.document)

        // Verify MotionConfig conversion retains all 17 fields without derived filterParams leakage
        val mc = MotionConfig(
            gyroMode = GyroMode.TOGGLE,
            sensitivityX = 1.8f,
            sensitivityY = 0.9f,
            deadzone = 0.04f,
            smoothing = 0.5f,
            yawSpace = YawSpace.LOCAL,
            tiltEnabled = true,
            tiltRangeDegrees = 60f,
            tiltAxis = TiltAxis.PITCH,
            fullScaleRadPerSec = 4.0f,
            filterParams = OneEuroFilterParams(minCutoffHz = 99f, beta = 1f, dCutoffHz = 3f),
            accelerationCurve = ResponseCurve.expo(1.6f),
            tiltTargetAxis = TiltOutputAxis.RIGHT_Y,
            tiltCenterDegrees = 10f,
            tiltDeadzone = 0.1f,
            tiltCurve = ResponseCurve.expo(1.3f),
            tiltSmoothing = 0.2f,
            tiltFilterParams = OneEuroFilterParams(minCutoffHz = 77f, beta = 2f, dCutoffHz = 4f),
            motionOutput = MotionOutput.DSU,
        )
        val roundTrippedMotion = LayoutMotionConfig.fromMotionConfig(mc).toMotionConfig()
        assertEquals(mc.gyroMode, roundTrippedMotion.gyroMode)
        assertEquals(mc.motionOutput, roundTrippedMotion.motionOutput)
        assertEquals(mc.tiltSmoothing, roundTrippedMotion.tiltSmoothing)
        // Derived filterParams are recomputed from smoothing rather than copied from custom overrides
        assertEquals(OneEuroFilterParams.fromSmoothing(0.5f), roundTrippedMotion.effectiveFilterParams())
    }

    @Test
    fun activePcActionsEncodeCleanlyAndUnknownNamesWarn() {
        val doc = sampleDocument().let { base ->
            base.copy(
                widgets = base.widgets + listOf(
                    LayoutWidget(
                        id = "act_key",
                        type = WidgetType.BUTTON,
                        x = 0.40f,
                        y = 0.80f,
                        w = 0.08f,
                        h = 0.10f,
                        action = LayoutAction.Key("KEY_SPACE", modifiers = listOf("SHIFT")),
                    ),
                    LayoutWidget(
                        id = "act_mb",
                        type = WidgetType.BUTTON,
                        x = 0.50f,
                        y = 0.80f,
                        w = 0.08f,
                        h = 0.10f,
                        action = LayoutAction.MouseButton("LEFT"),
                    ),
                    LayoutWidget(
                        id = "act_mm",
                        type = WidgetType.BUTTON,
                        x = 0.60f,
                        y = 0.80f,
                        w = 0.08f,
                        h = 0.10f,
                        action = LayoutAction.MouseMove(12.5f, -4.0f),
                    ),
                ),
            )
        }

        val encoded = codec.encode(doc) as LayoutEncodeResult.Success
        assertTrue("Expected no warnings for valid PC actions: ${encoded.warnings}", encoded.warnings.isEmpty())

        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertTrue("Expected no warnings on decode: ${decoded.warnings}", decoded.warnings.isEmpty())
        assertEquals(doc, decoded.document)

        val badNames = sampleDocument().let { base ->
            base.copy(
                widgets = base.widgets + listOf(
                    LayoutWidget(
                        id = "bad_key",
                        type = WidgetType.BUTTON,
                        x = 0.40f,
                        y = 0.80f,
                        w = 0.08f,
                        h = 0.10f,
                        action = LayoutAction.Key("NOT_A_REAL_KEY", modifiers = listOf("HYPER")),
                    ),
                    LayoutWidget(
                        id = "bad_mb",
                        type = WidgetType.BUTTON,
                        x = 0.50f,
                        y = 0.80f,
                        w = 0.08f,
                        h = 0.10f,
                        action = LayoutAction.MouseButton("SIDE_99"),
                    ),
                ),
            )
        }
        val badValidation = LayoutValidator.validate(badNames)
        assertTrue(badValidation.isValid)
        assertEquals(3, badValidation.warnings.size)
    }

    @Test
    fun touchpadWidgetRoundTripsAndValidatesOptionsAndNullAction() {
        val doc = sampleDocument().let { base ->
            base.copy(
                widgets = base.widgets + LayoutWidget(
                    id = "pad",
                    type = WidgetType.TOUCHPAD,
                    x = 0.25f,
                    y = 0.25f,
                    w = 0.40f,
                    h = 0.40f,
                    label = "PAD",
                    touchpadOptions = TouchpadOptions(
                        sensitivity = 1.75f,
                        tapToClick = true,
                        twoFingerScroll = true,
                        invertScroll = true,
                    ),
                ),
            )
        }
        val encoded = codec.encode(doc) as LayoutEncodeResult.Success
        assertTrue(encoded.warnings.isEmpty())
        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertEquals(doc, decoded.document)

        // TOUCHPAD with non-null action rejected
        assertInvalid(
            sampleDocument().copy(
                widgets = listOf(
                    LayoutWidget(
                        id = "bad_pad",
                        type = WidgetType.TOUCHPAD,
                        x = 0.1f,
                        y = 0.1f,
                        w = 0.3f,
                        h = 0.3f,
                        action = LayoutAction.MouseButton("LEFT"),
                    ),
                ),
            ),
            "TOUCHPAD",
        )
        // touchpadOptions on wrong widget type rejected
        assertInvalid(
            sampleDocument().copy(
                widgets = listOf(
                    LayoutWidget(
                        id = "bad_opts",
                        type = WidgetType.BUTTON,
                        x = 0.1f,
                        y = 0.1f,
                        w = 0.2f,
                        h = 0.2f,
                        touchpadOptions = TouchpadOptions(),
                    ),
                ),
            ),
            "touchpadOptions",
        )
        // invalid sensitivity rejected
        assertInvalid(
            sampleDocument().copy(
                widgets = listOf(
                    LayoutWidget(
                        id = "bad_sens",
                        type = WidgetType.TOUCHPAD,
                        x = 0.1f,
                        y = 0.1f,
                        w = 0.3f,
                        h = 0.3f,
                        touchpadOptions = TouchpadOptions(sensitivity = 0f),
                    ),
                ),
            ),
            "sensitivity",
        )
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val raw = """
            {
              "schemaVersion": 1,
              "id": "unknowns",
              "name": "Unknowns",
              "futureTopLevel": { "nested": [1, 2, 3] },
              "motion": { "gyroMode": "OFF", "futureMotionFlag": true },
              "widgets": [
                {
                  "id": "b1",
                  "type": "BUTTON",
                  "x": 0.1,
                  "y": 0.1,
                  "w": 0.1,
                  "h": 0.1,
                  "futureWidgetProp": "ignored",
                  "action": { "kind": "GamepadButton", "button": "A", "futureActionField": 42 }
                }
              ]
            }
        """.trimIndent()
        val res = codec.decode(raw)
        assertTrue(res is LayoutDecodeResult.Success)
        val doc = (res as LayoutDecodeResult.Success).document
        assertEquals("Unknowns", doc.name)
        assertEquals(1, doc.widgets.size)
    }

    @Test
    fun defaultStickOriginModeIsFixedAndBomIsAccepted() {
        assertEquals(StickOriginMode.FIXED, StickOptions().originMode)
        val raw = "\uFEFF" + """{"schemaVersion":1,"id":"bom_test","name":"BOM","widgets":[]}"""
        val fromString = codec.decode(raw) as LayoutDecodeResult.Success
        assertEquals("bom_test", fromString.document.id)

        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            """{"schemaVersion":1,"id":"bom_bytes","name":"BOM","widgets":[]}""".encodeToByteArray()
        val fromBytes = codec.decode(bomBytes) as LayoutDecodeResult.Success
        assertEquals("bom_bytes", fromBytes.document.id)
    }

    @Test
    fun actionRequirementsAndStickTargetRules() {
        val base = sampleDocument()

        // Stick without stickOptions
        assertInvalid(
            base.copy(widgets = listOf(LayoutWidget("s_no_opts", WidgetType.STICK, 0.1f, 0.1f, 0.2f, 0.2f))),
            "stickOptions",
        )
        // Stick without target
        assertInvalid(
            base.copy(
                widgets = listOf(
                    LayoutWidget("s_no_target", WidgetType.STICK, 0.1f, 0.1f, 0.2f, 0.2f, stickOptions = StickOptions()),
                ),
            ),
            "target",
        )
        // Two sticks on the same target
        assertInvalid(
            base.copy(
                widgets = listOf(
                    LayoutWidget("s1", WidgetType.STICK, 0.1f, 0.1f, 0.2f, 0.2f, stickOptions = StickOptions(target = StickTarget.RIGHT)),
                    LayoutWidget("s2", WidgetType.STICK, 0.5f, 0.1f, 0.2f, 0.2f, stickOptions = StickOptions(target = StickTarget.RIGHT)),
                ),
            ),
            "Duplicate stick target",
        )
        // TRIGGER without Trigger action
        assertInvalid(
            base.copy(widgets = listOf(LayoutWidget("t_no_act", WidgetType.TRIGGER, 0.1f, 0.1f, 0.1f, 0.1f))),
            "Trigger action",
        )
        // TRIGGER with wrong action
        assertInvalid(
            base.copy(
                widgets = listOf(
                    LayoutWidget(
                        "t_bad_act",
                        WidgetType.TRIGGER,
                        0.1f,
                        0.1f,
                        0.1f,
                        0.1f,
                        action = LayoutAction.GamepadButton(GamepadButtonId.A),
                    ),
                ),
            ),
            "Trigger action",
        )
        // BUTTON with no action is a warning (valid)
        val btnNoAct = LayoutValidator.validate(
            base.copy(widgets = listOf(LayoutWidget("b_empty", WidgetType.BUTTON, 0.1f, 0.1f, 0.1f, 0.1f))),
        )
        assertTrue(btnNoAct.isValid)
        assertTrue(btnNoAct.warnings.any { it.contains("no action") })

        // DPAD needs no action (valid, no warnings)
        val dpadNoAct = LayoutValidator.validate(
            base.copy(widgets = listOf(LayoutWidget("d_empty", WidgetType.DPAD, 0.1f, 0.1f, 0.2f, 0.2f))),
        )
        assertTrue(dpadNoAct.isValid)
        assertTrue(dpadNoAct.warnings.isEmpty())
    }

    @Test
    fun rejectsInvalidLayoutIdAndLongDescription() {
        val base = sampleDocument()
        assertInvalid(base.copy(id = ""), "Layout id")
        assertInvalid(base.copy(id = "BadUpper"), "Layout id")
        assertInvalid(base.copy(id = "has space"), "Layout id")
        assertInvalid(base.copy(id = "a".repeat(65)), "Layout id")
        assertInvalid(base.copy(description = "d".repeat(201)), "description")

        val validBoundary = LayoutValidator.validate(
            base.copy(id = "a".repeat(64), description = "d".repeat(200)),
        )
        assertTrue(validBoundary.isValid)
    }

    @Test
    fun rejectsNewerAndInvalidSchemaVersions() {
        val newer = """{"schemaVersion": 2, "name": "Future", "widgets": []}"""
        val newerRes = codec.decode(newer) as LayoutDecodeResult.Failure
        assertTrue(newerRes.message.contains("2"))
        assertTrue(newerRes.message.contains("newer", ignoreCase = true))

        val zero = """{"schemaVersion": 0, "name": "Zero", "widgets": []}"""
        assertTrue(codec.decode(zero) is LayoutDecodeResult.Failure)

        val missing = """{"name": "NoVer", "widgets": []}"""
        assertTrue(codec.decode(missing) is LayoutDecodeResult.Failure)
    }

    @Test
    fun rejectsMalformedAndOversizedInputs() {
        assertTrue(codec.decode("{not valid json") is LayoutDecodeResult.Failure)
        assertTrue(codec.decode("[]") is LayoutDecodeResult.Failure)
        assertTrue(codec.decode("""{"schemaVersion": 1, "widgets": "bad"}""") is LayoutDecodeResult.Failure)

        val oversized = ByteArray(LayoutCodec.MAX_FILE_BYTES + 1) { ' '.code.toByte() }
        val overRes = codec.decode(oversized) as LayoutDecodeResult.Failure
        assertTrue(overRes.message.contains("256 KiB"))

        val overString = " ".repeat(LayoutCodec.MAX_FILE_BYTES + 1)
        assertTrue(codec.decode(overString) is LayoutDecodeResult.Failure)
    }

    @Test
    fun rejectsValidationRuleViolations() {
        val base = sampleDocument()

        // Duplicate widget IDs
        val dupWidget = base.copy(widgets = listOf(base.widgets[2], base.widgets[2]))
        assertInvalid(dupWidget, "Duplicate widget id")

        // > 80 widgets
        val tooManyWidgets = base.copy(
            widgets = (1..81).map { i ->
                LayoutWidget(id = "w_$i", type = WidgetType.BUTTON, x = 0.0f, y = 0.0f, w = 0.05f, h = 0.05f)
            },
        )
        assertInvalid(tooManyWidgets, "80")

        // Out-of-bounds widget
        assertInvalid(
            base.copy(widgets = listOf(LayoutWidget("bad", WidgetType.BUTTON, x = 0.9f, y = 0.1f, w = 0.2f, h = 0.1f))),
            "exceed normalized",
        )
        // Too small widget
        assertInvalid(
            base.copy(widgets = listOf(LayoutWidget("tiny", WidgetType.BUTTON, x = 0.1f, y = 0.1f, w = 0.01f, h = 0.1f))),
            "0.02",
        )
        // Bad opacity and hitPadding
        assertInvalid(
            base.copy(widgets = listOf(LayoutWidget("op", WidgetType.BUTTON, x = 0.1f, y = 0.1f, w = 0.1f, h = 0.1f, opacity = 1.5f))),
            "opacity",
        )
        assertInvalid(
            base.copy(widgets = listOf(LayoutWidget("hp", WidgetType.BUTTON, x = 0.1f, y = 0.1f, w = 0.1f, h = 0.1f, hitPadding = 0.2f))),
            "hitPadding",
        )
        // Empty visibleWhen.gyroModes
        assertInvalid(
            base.copy(
                widgets = listOf(
                    LayoutWidget(
                        "vw",
                        WidgetType.BUTTON,
                        0.1f,
                        0.1f,
                        0.1f,
                        0.1f,
                        visibleWhen = WidgetVisibilitySpec(gyroModes = emptyList()),
                    ),
                ),
            ),
            "gyroModes",
        )
        // Mismatched type options
        assertInvalid(
            base.copy(
                widgets = listOf(
                    LayoutWidget("mismatch", WidgetType.BUTTON, 0.1f, 0.1f, 0.1f, 0.1f, stickOptions = StickOptions()),
                ),
            ),
            "stickOptions",
        )
        // Unknown macro reference
        assertInvalid(
            base.copy(
                widgets = listOf(
                    LayoutWidget("mref", WidgetType.BUTTON, 0.1f, 0.1f, 0.1f, 0.1f, action = LayoutAction.Macro("missing")),
                ),
            ),
            "unknown macroId",
        )
        // Macro limits: >32 steps, >10_000 ms total, rate > 20 Hz, WAIT with 0 ms
        assertInvalid(
            base.copy(
                macros = listOf(
                    MacroDefinition(
                        id = "m_bad_rate",
                        name = "Bad",
                        repeatRateHz = 25f,
                        steps = listOf(MacroStep(MacroStepType.WAIT, durationMs = 100)),
                    ),
                ),
            ),
            "repeatRateHz",
        )
        assertInvalid(
            base.copy(
                macros = listOf(
                    MacroDefinition(
                        id = "m_too_long",
                        name = "TooLong",
                        steps = listOf(
                            MacroStep(MacroStepType.WAIT, durationMs = 5000),
                            MacroStep(MacroStepType.WAIT, durationMs = 5000),
                            MacroStep(MacroStepType.WAIT, durationMs = 100),
                        ),
                    ),
                ),
            ),
            "total duration",
        )
        assertInvalid(
            base.copy(
                macros = listOf(
                    MacroDefinition(
                        id = "m_too_many_steps",
                        name = "Many",
                        steps = (1..33).map { MacroStep(MacroStepType.WAIT, durationMs = 10) },
                    ),
                ),
            ),
            "32 steps",
        )
        assertInvalid(
            base.copy(
                macros = listOf(
                    MacroDefinition(
                        id = "m_zero_wait",
                        name = "ZeroWait",
                        steps = listOf(MacroStep(MacroStepType.WAIT, durationMs = 0)),
                    ),
                ),
            ),
            "WAIT",
        )
        // Motion config invalid smoothing
        assertInvalid(
            base.copy(motion = LayoutMotionConfig(smoothing = 1.5f)),
            "motion.smoothing",
        )
    }

    @Test
    fun hardwareBindingsRoundTripDefaultEmptyAndValidation() {
        // Missing hardwareBindings defaults to empty list (schemaVersion = 1 backward compat)
        val legacyJson = """{"schemaVersion":1,"id":"legacy_hw","name":"Legacy","widgets":[]}"""
        val decodedLegacy = codec.decode(legacyJson) as LayoutDecodeResult.Success
        assertTrue(decodedLegacy.document.hardwareBindings.isEmpty())

        val docWithHw = sampleDocument().copy(
            hardwareBindings = listOf(
                HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_UP, "Vol Up", LayoutAction.GamepadButton(GamepadButtonId.LB)),
                HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_DOWN, "Vol Down", LayoutAction.Trigger(TriggerTarget.RIGHT)),
                HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_BUTTON_L1, "Shoulder L1", LayoutAction.Key("SPACE", listOf("CTRL"))),
                HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_BUTTON_R1, "Shoulder R1", LayoutAction.MouseButton("LEFT")),
            ),
        )
        val encoded = codec.encode(docWithHw) as LayoutEncodeResult.Success
        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertEquals(docWithHw.hardwareBindings, decoded.document.hardwareBindings)

        // System keys rejected (Home=3, Back=4, Power=26, AppSwitch=187)
        for (badKey in listOf(3, 4, 26, 187)) {
            assertInvalid(
                sampleDocument().copy(
                    hardwareBindings = listOf(
                        HardwareKeyBinding(badKey, "Bad", LayoutAction.GamepadButton(GamepadButtonId.A)),
                    ),
                ),
                "not an allowed physical button",
            )
        }
        // Duplicate keyCode rejected
        assertInvalid(
            sampleDocument().copy(
                hardwareBindings = listOf(
                    HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_UP, "V1", LayoutAction.GamepadButton(GamepadButtonId.A)),
                    HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_UP, "V2", LayoutAction.GamepadButton(GamepadButtonId.B)),
                ),
            ),
            "Duplicate hardware binding",
        )
        // Blank label rejected
        assertInvalid(
            sampleDocument().copy(
                hardwareBindings = listOf(
                    HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_UP, "  ", LayoutAction.GamepadButton(GamepadButtonId.A)),
                ),
            ),
            "label",
        )
        // >16 bindings rejected
        val seventeen = (0 until 17).map { i ->
            HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_BUTTON_1 + (i % 16), "B$i", LayoutAction.GamepadButton(GamepadButtonId.A))
        }
        assertInvalid(sampleDocument().copy(hardwareBindings = seventeen), "16")
        // Unsupported action rejected
        assertInvalid(
            sampleDocument().copy(
                hardwareBindings = listOf(
                    HardwareKeyBinding(HardwareKeyAllowlist.KEYCODE_VOLUME_UP, "Vol", LayoutAction.Recenter),
                ),
            ),
            "action must be",
        )
    }

    @Test
    fun stickDeadzoneShapeOuterDeadzoneAndTriggerStickyHairTriggerRoundTripAndValidation() {
        val doc = sampleDocument().copy(
            widgets = listOf(
                LayoutWidget(
                    id = "ls",
                    type = WidgetType.STICK,
                    x = 0.08f,
                    y = 0.35f,
                    w = 0.18f,
                    h = 0.32f,
                    stickOptions = StickOptions(
                        target = StickTarget.LEFT,
                        deadzone = 0.15f,
                        deadzoneShape = io.github.adyan5786.phantompad.core.input.StickDeadzoneShape.AXIAL,
                        outerDeadzone = 0.10f,
                    ),
                ),
                LayoutWidget(
                    id = "lt",
                    type = WidgetType.TRIGGER,
                    x = 0.05f,
                    y = 0.05f,
                    w = 0.12f,
                    h = 0.20f,
                    action = LayoutAction.Trigger(TriggerTarget.LEFT),
                    triggerOptions = TriggerOptions(
                        mode = TriggerMode.SLIDER,
                        axis = SliderAxis.VERTICAL_DOWN,
                        deadzone = 0.10f,
                        sticky = true,
                        hairTriggerThreshold = 0.60f,
                    ),
                ),
            ),
        )
        val encoded = codec.encode(doc) as LayoutEncodeResult.Success
        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertEquals(doc, decoded.document)

        // Legacy JSON missing new optional fields decodes with v1.2 defaults
        val legacyJson = """
            {"schemaVersion":1,"id":"legacy_dz","name":"Legacy","widgets":[
              {"id":"ls","type":"STICK","x":0.1,"y":0.1,"w":0.2,"h":0.2,"stickOptions":{"target":"LEFT"}},
              {"id":"lt","type":"TRIGGER","x":0.4,"y":0.1,"w":0.2,"h":0.2,"action":{"kind":"Trigger","target":"LEFT"}}
            ]}
        """.trimIndent()
        val legacyDoc = (codec.decode(legacyJson) as LayoutDecodeResult.Success).document
        val legacyStick = legacyDoc.widgets[0].stickOptions!!
        assertEquals(io.github.adyan5786.phantompad.core.input.StickDeadzoneShape.RADIAL, legacyStick.deadzoneShape)
        assertEquals(0.0f, legacyStick.outerDeadzone, 0f)
        assertEquals(TriggerOptions(), TriggerOptions(sticky = false, hairTriggerThreshold = 1.0f))

        // Invalid outerDeadzone bounds
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[0].copy(stickOptions = StickOptions(target = StickTarget.LEFT, outerDeadzone = -0.01f)),
                ),
            ),
            "outerDeadzone",
        )
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[0].copy(stickOptions = StickOptions(target = StickTarget.LEFT, outerDeadzone = 0.51f)),
                ),
            ),
            "outerDeadzone",
        )
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[0].copy(stickOptions = StickOptions(target = StickTarget.LEFT, deadzone = 0.60f, outerDeadzone = 0.40f)),
                ),
            ),
            "deadzone + outerDeadzone",
        )
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[0].copy(stickOptions = StickOptions(target = StickTarget.LEFT, outerDeadzone = Float.NaN)),
                ),
            ),
            "outerDeadzone",
        )

        // Invalid hairTriggerThreshold bounds
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[1].copy(triggerOptions = TriggerOptions(hairTriggerThreshold = 0.0f)),
                ),
            ),
            "hairTriggerThreshold",
        )
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[1].copy(triggerOptions = TriggerOptions(hairTriggerThreshold = 1.01f)),
                ),
            ),
            "hairTriggerThreshold",
        )
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[1].copy(triggerOptions = TriggerOptions(deadzone = 0.30f, hairTriggerThreshold = 0.30f)),
                ),
            ),
            "hairTriggerThreshold must be > deadzone",
        )
        assertInvalid(
            doc.copy(
                widgets = listOf(
                    doc.widgets[1].copy(triggerOptions = TriggerOptions(hairTriggerThreshold = Float.POSITIVE_INFINITY)),
                ),
            ),
            "hairTriggerThreshold",
        )
    }

    @Test
    fun v140AdditiveFieldsRoundTripDefaultsAndRejections() {
        // v1.2/v1.3 minimal JSON decodes cleanly with v1.4.0 defaults
        val legacyJson = """
            {"schemaVersion":1,"id":"legacy_v13","name":"Legacy v1.3","widgets":[
              {"id":"pad","type":"TOUCHPAD","x":0.2,"y":0.2,"w":0.4,"h":0.4,"touchpadOptions":{"sensitivity":1.5}}
            ]}
        """.trimIndent()
        val legacyDoc = (codec.decode(legacyJson) as LayoutDecodeResult.Success).document
        assertEquals(LayoutOrientation.LANDSCAPE, legacyDoc.orientation)
        assertNull(legacyDoc.landscapeVariant)
        assertEquals(1.0f, legacyDoc.controlScale, 0f)
        assertNull(legacyDoc.menuPosition)
        assertNull(legacyDoc.background)
        val legacyTp = legacyDoc.widgets[0].touchpadOptions!!
        assertEquals(1.5f, legacyTp.sensitivity, 0f)
        assertTrue(legacyTp.scrollStrip)
        assertFalse(legacyTp.clickZones)
        assertTrue(legacyTp.inertia)
        assertTrue(legacyTp.acceleration)
        assertTrue(legacyTp.pinchZoom)
        assertTrue(legacyTp.gestures)

        // Full v1.4.0 document round-trips cleanly
        val v140Doc = LayoutDocument(
            id = "v140_full",
            name = "v1.4.0 Full",
            orientation = LayoutOrientation.AUTO,
            controlScale = 1.15f,
            menuPosition = NormalizedPoint(0.25f, 0.92f),
            background = LayoutBackground(assetId = "bg_neon-01", dimAlpha = 0.65f),
            widgets = listOf(
                LayoutWidget(
                    id = "btn_icon",
                    type = WidgetType.BUTTON,
                    x = 0.1f,
                    y = 0.1f,
                    w = 0.15f,
                    h = 0.15f,
                    label = "A",
                    iconAssetId = "icon_sword_1",
                    action = LayoutAction.GamepadButton(GamepadButtonId.A),
                ),
                LayoutWidget(
                    id = "tp_full",
                    type = WidgetType.TOUCHPAD,
                    x = 0.3f,
                    y = 0.3f,
                    w = 0.5f,
                    h = 0.4f,
                    touchpadOptions = TouchpadOptions(
                        sensitivity = 2.0f,
                        tapToClick = false,
                        twoFingerScroll = false,
                        invertScroll = true,
                        scrollStrip = false,
                        clickZones = true,
                        inertia = false,
                        acceleration = false,
                        pinchZoom = false,
                        gestures = false,
                    ),
                ),
            ),
            landscapeVariant = LayoutVariant(
                widgets = listOf(
                    LayoutWidget(
                        id = "ls_btn",
                        type = WidgetType.BUTTON,
                        x = 0.7f,
                        y = 0.6f,
                        w = 0.1f,
                        h = 0.15f,
                        label = "B",
                        iconAssetId = "icon_shield-2",
                        action = LayoutAction.GamepadButton(GamepadButtonId.B),
                    ),
                ),
                menuPosition = NormalizedPoint(0.5f, 0.08f),
            ),
            motion = LayoutMotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.TOGGLE),
        )
        val encoded = codec.encode(v140Doc) as LayoutEncodeResult.Success
        val decoded = codec.decode(encoded.json) as LayoutDecodeResult.Success
        assertEquals(v140Doc, decoded.document)
        assertTrue(decoded.warnings.any { it.contains("DSU", ignoreCase = true) })

        // Reject out-of-range controlScale
        assertInvalid(v140Doc.copy(controlScale = 0.74f), "controlScale")
        assertInvalid(v140Doc.copy(controlScale = 1.26f), "controlScale")
        assertInvalid(v140Doc.copy(controlScale = Float.NaN), "controlScale")

        // Reject out-of-range menuPosition
        assertInvalid(v140Doc.copy(menuPosition = NormalizedPoint(-0.1f, 0.5f)), "menuPosition")
        assertInvalid(v140Doc.copy(menuPosition = NormalizedPoint(0.5f, 1.1f)), "menuPosition")
        assertInvalid(
            v140Doc.copy(landscapeVariant = LayoutVariant(menuPosition = NormalizedPoint(Float.POSITIVE_INFINITY, 0.5f))),
            "landscapeVariant.menuPosition",
        )

        // Reject invalid background assetId or dimAlpha
        assertInvalid(v140Doc.copy(background = LayoutBackground("../secret", 0.5f)), "background.assetId")
        assertInvalid(v140Doc.copy(background = LayoutBackground("file:///sdcard/bg.png", 0.5f)), "background.assetId")
        assertInvalid(v140Doc.copy(background = LayoutBackground("UPPERCASE", 0.5f)), "background.assetId")
        assertInvalid(v140Doc.copy(background = LayoutBackground("bg_ok", -0.05f)), "background.dimAlpha")
        assertInvalid(v140Doc.copy(background = LayoutBackground("bg_ok", 0.91f)), "background.dimAlpha")

        // Reject iconAssetId on non-BUTTON or with path/invalid chars
        assertInvalid(
            v140Doc.copy(
                widgets = listOf(
                    LayoutWidget(
                        id = "tp_bad_icon",
                        type = WidgetType.TOUCHPAD,
                        x = 0.2f,
                        y = 0.2f,
                        w = 0.3f,
                        h = 0.3f,
                        iconAssetId = "valid_id",
                    ),
                ),
            ),
            "iconAssetId is only valid for BUTTON",
        )
        assertInvalid(
            v140Doc.copy(
                widgets = listOf(
                    LayoutWidget(
                        id = "btn_bad_icon",
                        type = WidgetType.BUTTON,
                        x = 0.2f,
                        y = 0.2f,
                        w = 0.1f,
                        h = 0.1f,
                        iconAssetId = "dir/icon",
                        action = LayoutAction.GamepadButton(GamepadButtonId.A),
                    ),
                ),
            ),
            "iconAssetId must match",
        )

        // Reject >80 widgets in landscapeVariant
        val tooMany = (1..81).map { i ->
            LayoutWidget(id = "lv_$i", type = WidgetType.BUTTON, x = 0.0f, y = 0.0f, w = 0.05f, h = 0.05f)
        }
        assertInvalid(
            v140Doc.copy(landscapeVariant = LayoutVariant(widgets = tooMany)),
            "landscapeVariant widgets",
        )
    }

    private fun assertInvalid(doc: LayoutDocument, expectedSubstring: String) {
        val result = LayoutValidator.validate(doc)
        assertFalse("Expected validation failure for $expectedSubstring", result.isValid)
        assertTrue(
            "Expected '$expectedSubstring' in ${result.errors}",
            result.errors.any { it.contains(expectedSubstring, ignoreCase = true) },
        )
        assertTrue(codec.encode(doc) is LayoutEncodeResult.Failure)
    }
}
