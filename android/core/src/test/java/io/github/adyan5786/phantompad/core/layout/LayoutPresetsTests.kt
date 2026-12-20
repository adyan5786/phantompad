package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.WideControllerLayout
import io.github.adyan5786.phantompad.core.pad.XboxControllerLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutPresetsTests {
    private val codec = LayoutCodec()

    @Test
    fun loadsAndValidatesEveryBuiltInPreset() {
        assertEquals(6, LayoutPresets.PRESET_IDS.size)
        assertEquals(LayoutPresets.SWITCH_ID, LayoutPresets.DEFAULT_ID)
        assertEquals(6, BuiltinLayouts.ALL.size)

        for (id in LayoutPresets.PRESET_IDS) {
            assertTrue("Preset '$id' should be read-only", LayoutPresets.isReadOnly(id))
            val raw = LayoutPresets.loadJson(id)
            assertNotNull("Missing JSON asset for preset '$id'", raw)

            val decoded = codec.decode(raw!!)
            assertTrue(
                "Preset '$id' failed decode/validation: $decoded",
                decoded is LayoutDecodeResult.Success,
            )
            val doc = (decoded as LayoutDecodeResult.Success).document
            assertEquals(id, doc.id)
            assertTrue("Preset '$id' should have widgets", doc.widgets.isNotEmpty())
            val validation = LayoutValidator.validate(doc)
            assertTrue("Preset '$id' validation errors: ${validation.errors}", validation.isValid)
        }
    }

    @Test
    fun switchPresetMatchesWideControllerLayoutWithinTolerance() {
        val doc = LayoutPresets.SWITCH
        val expected = WideControllerLayout.WIDGETS.filter { it.action != XboxControllerLayout.CONTROL_NONE }
        assertEquals(expected.size, doc.widgets.size)

        val byId = doc.widgets.associateBy { it.id }
        for (def in expected) {
            val w = byId[def.id]
            assertNotNull("Missing widget '${def.id}' in switch preset", w)
            val expX = def.cx - def.w * 0.5f
            val expY = def.cy - def.h * 0.5f
            assertEquals("${def.id}.x", expX, w!!.x, 0.001f)
            assertEquals("${def.id}.y", expY, w.y, 0.001f)
            assertEquals("${def.id}.w", def.w, w.w, 0.001f)
            assertEquals("${def.id}.h", def.h, w.h, 0.001f)
        }

        // Verify stick touch zones are created on build and GYRO widget exists
        val built = ControllerWidgetLayout.fromDocument(doc, RectZone(0f, 0f, 1600f, 900f))
        assertEquals(2, built.widgets.filterIsInstance<StickWidget>().size)
        val gyro = byId["gyro"]
        assertNotNull(gyro)
        assertEquals(LayoutAction.MotionSwitch, gyro!!.action)

        // Verify positional mapping of Switch face buttons to Xbox actions
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.B), byId["b"]!!.action)
        assertEquals("A", byId["b"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.A), byId["a"]!!.action)
        assertEquals("B", byId["a"]!!.label)
    }

    @Test
    fun xboxPresetMatchesXboxControllerLayoutWithinTolerance() {
        val doc = LayoutPresets.XBOX
        val byId = doc.widgets.associateBy { it.id }

        val old = XboxControllerLayout()
        val width = 1000f
        val height = 1000f
        assertTrue(old.update(width, height))

        fun assertRectMatches(id: String, left: Float, top: Float, right: Float, bottom: Float) {
            val w = byId[id]
            assertNotNull("Missing widget '$id' in xbox preset", w)
            assertEquals("$id.x", left / width, w!!.x, 0.001f)
            assertEquals("$id.y", top / height, w.y, 0.001f)
            assertEquals("$id.w", (right - left) / width, w.w, 0.001f)
            assertEquals("$id.h", (bottom - top) / height, w.h, 0.001f)
        }

        assertRectMatches("lt", old.ltLeft, old.ltTop, old.ltRight, old.ltBottom)
        assertRectMatches("lb", old.lbLeft, old.lbTop, old.lbRight, old.lbBottom)
        assertRectMatches("rt", old.rtLeft, old.rtTop, old.rtRight, old.rtBottom)
        assertRectMatches("rb", old.rbLeft, old.rbTop, old.rbRight, old.rbBottom)
        assertRectMatches("back", old.backLeft, old.backTop, old.backRight, old.backBottom)
        assertRectMatches("start", old.startLeft, old.startTop, old.startRight, old.startBottom)

        val lStick = byId["left_stick"]!!
        assertEquals(old.leftStickCx / width, lStick.x + lStick.w * 0.5f, 0.001f)
        assertEquals(old.leftStickCy / height, lStick.y + lStick.h * 0.5f, 0.001f)
        assertEquals((old.leftStickCx - old.stickRadius) / width, lStick.x, 0.001f)
        assertEquals(0.16f * 2f, lStick.h, 0.001f)

        val rStick = byId["right_stick"]!!
        assertEquals(old.rightStickCx / width, rStick.x + rStick.w * 0.5f, 0.001f)
        assertEquals(old.rightStickCy / height, rStick.y + rStick.h * 0.5f, 0.001f)

        val dpad = byId["dpad"]!!
        assertEquals(old.dpadCx / width, dpad.x + dpad.w * 0.5f, 0.001f)
        assertEquals(old.dpadCy / height, dpad.y + dpad.h * 0.5f, 0.001f)
        assertEquals(old.dpadRadius * 2f / height, dpad.h, 0.001f)

        val aBtn = byId["a"]!!
        val yBtn = byId["y"]!!
        assertEquals(old.aCy / height, aBtn.y + aBtn.h * 0.5f, 0.001f)
        assertEquals(old.yCy / height, yBtn.y + yBtn.h * 0.5f, 0.001f)
        assertEquals(old.abxyRadius * 2f / height, aBtn.h, 0.001f)
    }

    @Test
    fun dualsenseFpsRacingAndMinimalPresetsHaveExpectedFeatures() {
        val ds = LayoutPresets.DUALSENSE.widgets.associateBy { it.id }
        assertEquals("shape_cross", ds["cross"]?.iconId)
        assertEquals("shape_circle", ds["circle"]?.iconId)
        assertEquals("shape_square", ds["square"]?.iconId)
        assertEquals("magenta", ds["square"]?.colorToken)
        assertEquals("shape_triangle", ds["triangle"]?.iconId)
        assertEquals("L1", ds["l1"]?.label)
        assertEquals("R1", ds["r1"]?.label)
        assertEquals("L2", ds["l2"]?.label)
        assertEquals("R2", ds["r2"]?.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.BACK), ds["create"]?.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.START), ds["options"]?.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.GUIDE), ds["guide"]?.action)
        assertEquals(null, ds["guide"]?.iconId)
        val dsGyro = ds["gyro"]
        assertNotNull(dsGyro)
        assertEquals(LayoutAction.MotionSwitch, dsGyro!!.action)
        assertEquals(listOf(GyroMode.TOGGLE, GyroMode.HOLD), dsGyro.visibleWhen?.gyroModes)

        val fps = LayoutPresets.FPS
        assertEquals(GyroMode.HOLD, fps.motion.gyroMode)
        val fpsGyro = fps.widgets.firstOrNull { it.action == LayoutAction.MotionSwitch }
        assertNotNull(fpsGyro)
        assertEquals(ButtonInputMode.HOLD, fpsGyro!!.buttonOptions?.mode)

        val racing = LayoutPresets.RACING
        assertTrue(racing.motion.tiltEnabled)
        val triggers = racing.widgets.filter { it.type == WidgetType.TRIGGER }
        assertEquals(2, triggers.size)
        assertTrue(triggers.all { it.triggerOptions?.mode == TriggerMode.SLIDER })
        val racingRecenter = racing.widgets.firstOrNull { it.id == "recenter" }
        assertNotNull(racingRecenter)
        assertEquals("RECENTER", racingRecenter!!.label)
        assertEquals(MotionOutput.STICK, racingRecenter.visibleWhen?.motionOutput)
        assertEquals(true, racingRecenter.visibleWhen?.motionActive)

        val minimal = LayoutPresets.MINIMAL
        assertTrue(minimal.widgets.size < LayoutPresets.XBOX.widgets.size)
    }
}
