package io.github.adyan5786.phantompad.core.layout.editor

import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.ButtonInputMode
import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.DpadOptions
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.MacroDefinition
import io.github.adyan5786.phantompad.core.layout.MacroStep
import io.github.adyan5786.phantompad.core.layout.MacroStepType
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.TriggerOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.WidgetVisibilitySpec
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTests {

    private fun baseDoc(widgets: List<LayoutWidget> = emptyList()): LayoutDocument = LayoutDocument(
        id = "editor_test",
        name = "Editor Test",
        description = "Initial description",
        widgets = widgets,
    )

    private fun accept(state: EditorState, cmd: EditorCommand, coalesceKey: String? = null): EditorState {
        val result = LayoutEditor.apply(state, cmd, coalesceKey)
        assertTrue("Expected Accepted for $cmd but got $result", result is EditorResult.Accepted)
        val next = (result as EditorResult.Accepted).state
        val errors = LayoutValidator.validate(next.document).errors
        assertTrue("Accepted doc must be valid, got errors: $errors", errors.isEmpty())
        return next
    }

    private fun reject(state: EditorState, cmd: EditorCommand, coalesceKey: String? = null): EditorResult.Rejected {
        val result = LayoutEditor.apply(state, cmd, coalesceKey)
        assertTrue("Expected Rejected for $cmd but got $result", result is EditorResult.Rejected)
        return result as EditorResult.Rejected
    }

    @Test
    fun addWidgetDefaultsAndThirdStickRejected() {
        var s = createInitialState(baseDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON))
        s = accept(s, EditorCommand.AddWidget(WidgetType.TRIGGER))
        s = accept(s, EditorCommand.AddWidget(WidgetType.TRIGGER))
        s = accept(s, EditorCommand.AddWidget(WidgetType.DPAD))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))

        val sticks = s.document.widgets.filter { it.type == WidgetType.STICK }
        assertEquals(2, sticks.size)
        assertEquals(setOf(StickTarget.LEFT, StickTarget.RIGHT), sticks.map { it.stickOptions?.target }.toSet())
        val triggers = s.document.widgets.filter { it.type == WidgetType.TRIGGER }
        assertEquals(
            setOf(TriggerTarget.LEFT, TriggerTarget.RIGHT),
            triggers.map { (it.action as LayoutAction.Trigger).target }.toSet(),
        )
        val dpad = s.document.widgets.first { it.type == WidgetType.DPAD }
        assertEquals(DpadOptions.DEFAULT_DEADZONE_RATIO, dpad.dpadOptions?.deadzoneRatio ?: -1f, 1e-6f)

        val before = s
        reject(s, EditorCommand.AddWidget(WidgetType.STICK))
        assertEquals(before, s)
        reject(s, EditorCommand.AddWidget(widget = null, type = null))
        assertEquals(before, s)
    }

    @Test
    fun stickTargetCollisionAndTriggerActionRulesRejected() {
        var s = createInitialState(baseDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        val rightStickId = s.document.widgets.last().id

        val before = s
        reject(s, EditorCommand.SetStickOptions(rightStickId, StickOptions(target = StickTarget.LEFT)))
        assertEquals(before, s)
        reject(s, EditorCommand.DuplicateWidget(rightStickId))
        assertEquals(before, s)

        val badTrigger = LayoutWidget(
            id = "bad_trig",
            type = WidgetType.TRIGGER,
            x = 0.1f,
            y = 0.1f,
            w = 0.1f,
            h = 0.1f,
            action = null,
        )
        reject(s, EditorCommand.AddWidget(badTrigger))
        assertEquals(before, s)

        s = accept(s, EditorCommand.AddWidget(WidgetType.TRIGGER))
        val trigId = s.document.widgets.last().id
        val beforeAction = s
        reject(s, EditorCommand.SetAction(trigId, LayoutAction.GamepadButton(GamepadButtonId.A)))
        assertEquals(beforeAction, s)
        reject(s, EditorCommand.SetAction(trigId, null))
        assertEquals(beforeAction, s)
    }

    @Test
    fun duplicateWidgetIdAndDuplicateWithClampAccepted() {
        var s = createInitialState(baseDoc())
        val btn = WidgetDefaults.createDefaultWidget(s.document, WidgetType.BUTTON, id = "btn_a", rect = NormalizedRect(0.90f, 0.90f, 0.10f, 0.10f))!!
        s = accept(s, EditorCommand.AddWidget(btn))

        val before = s
        reject(s, EditorCommand.AddWidget(btn))
        assertEquals(before, s)
        reject(s, EditorCommand.DuplicateWidget("btn_a", newId = "btn_a"))
        assertEquals(before, s)
        reject(s, EditorCommand.DuplicateWidget("missing"))
        assertEquals(before, s)

        s = accept(s, EditorCommand.DuplicateWidget("btn_a", dx = 0.2f, dy = 0.2f))
        val dup = s.document.widgets.last()
        assertEquals("btn_a_copy", dup.id)
        assertTrue(isRectWithinCanvas(dup.rect()))
    }

    @Test
    fun moveResizeGeometryValidationAndOptInSnapClamp() {
        var s = createInitialState(baseDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON, rect = NormalizedRect(0.2f, 0.2f, 0.12f, 0.16f)))
        val id = s.document.widgets.first().id

        val before = s
        reject(s, EditorCommand.MoveWidget(id, -0.01f, 0.2f))
        reject(s, EditorCommand.MoveWidget(id, 0.95f, 0.2f))
        reject(s, EditorCommand.MoveWidget(id, Float.NaN, 0.2f))
        reject(s, EditorCommand.ResizeWidget(id, w = 0f, h = 0.1f))
        reject(s, EditorCommand.ResizeWidget(id, w = -0.1f, h = 0.1f))
        reject(s, EditorCommand.ResizeWidget(id, w = 0.01f, h = 0.1f))
        reject(s, EditorCommand.ResizeWidget(id, rect = NormalizedRect(0.9f, 0.9f, 0.2f, 0.2f)))
        assertEquals(before, s)

        s = accept(s, EditorCommand.MoveWidget(id, 0.99f, 0.21f, gridStep = 0.05f, clampToBounds = true))
        val moved = s.document.widgets.first()
        assertEquals(0.88f, moved.x, 1e-4f)
        assertEquals(0.20f, moved.y, 1e-4f)

        s = accept(s, EditorCommand.ResizeWidget(id, w = 0.11f, h = 0.14f, gridStep = 0.05f, clampToBounds = true))
        val resized = s.document.widgets.first()
        assertEquals(0.10f, resized.w, 1e-4f)
        assertEquals(0.15f, resized.h, 1e-4f)
    }

    @Test
    fun setPropertyAndTypeOptionGuards() {
        var s = createInitialState(baseDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.TRIGGER))
        s = accept(s, EditorCommand.AddWidget(WidgetType.DPAD))
        val (btnId, stickId, trigId, dpadId) = s.document.widgets.map { it.id }

        val before = s
        reject(s, EditorCommand.SetDpadOptions(btnId, DpadOptions()))
        reject(s, EditorCommand.SetStickOptions(dpadId, StickOptions(target = StickTarget.RIGHT)))
        reject(s, EditorCommand.SetTriggerOptions(btnId, TriggerOptions()))
        reject(s, EditorCommand.SetButtonOptions(trigId, ButtonOptions()))
        reject(s, EditorCommand.SetProperty.TouchZone(btnId, NormalizedRect(0.1f, 0.1f, 0.2f, 0.2f)))
        reject(s, EditorCommand.SetProperty.TouchZone(stickId, NormalizedRect(-0.1f, 0.1f, 0.2f, 0.2f)))
        reject(s, EditorCommand.SetProperty.HitPadding("unknown", 0.01f))
        reject(s, EditorCommand.SetVisibleWhen(btnId, WidgetVisibilitySpec(gyroModes = emptyList())))
        assertEquals(before, s)

        s = accept(s, EditorCommand.SetProperty.IconId(btnId, "custom_unknown_icon"))
        assertEquals("custom_unknown_icon", s.document.widgets.first { it.id == btnId }.iconId)
        s = accept(s, EditorCommand.SetProperty.IconId(btnId, null))
        assertNull(s.document.widgets.first { it.id == btnId }.iconId)
        s = accept(s, EditorCommand.SetProperty.Label(btnId, "Jump"))
        s = accept(s, EditorCommand.SetProperty.ColorToken(btnId, "accent"))
        s = accept(s, EditorCommand.SetProperty.HitPadding(btnId, 0.05f))
        s = accept(s, EditorCommand.SetProperty.Opacity(btnId, 0.7f))
        s = accept(s, EditorCommand.SetProperty.TouchZone(stickId, NormalizedRect(0.05f, 0.05f, 0.4f, 0.6f)))
        s = accept(s, EditorCommand.SetStickOptions(stickId, StickOptions(target = StickTarget.LEFT, originMode = StickOriginMode.FLOATING)))
        s = accept(s, EditorCommand.SetTriggerOptions(trigId, TriggerOptions(TriggerMode.SLIDER, SliderAxis.VERTICAL_UP, 0.05f)))
        s = accept(s, EditorCommand.SetButtonOptions(btnId, ButtonOptions(ButtonInputMode.TOGGLE)))
        s = accept(s, EditorCommand.SetDpadOptions(dpadId, DpadOptions(deadzoneRatio = 0.25f)))
        s = accept(s, EditorCommand.SetVisibleWhen(btnId, WidgetVisibilitySpec(gyroModes = listOf(GyroMode.HOLD))))
        s = accept(s, EditorCommand.ReorderWidget(dpadId, 0))
        assertEquals(dpadId, s.document.widgets.first().id)
    }

    @Test
    fun setMetaAndMotionValidation() {
        var s = createInitialState(baseDoc())
        val before = s
        reject(s, EditorCommand.SetMeta("   ", "desc"))
        reject(s, EditorCommand.SetMeta("a".repeat(65), "desc"))
        reject(s, EditorCommand.SetMeta("bad\u0000name", "desc"))
        reject(s, EditorCommand.SetMeta("\tbad", "desc"))
        reject(s, EditorCommand.SetMeta("bad\u200Bname", "desc"))
        reject(s, EditorCommand.SetMeta("Valid", "d".repeat(201)))
        reject(s, EditorCommand.SetMotionConfig(LayoutMotionConfig(smoothing = 2.0f)))
        assertEquals(before, s)

        s = accept(s, EditorCommand.SetMeta("  My Pad  ", "Custom desc", author = "Tester"))
        assertEquals("My Pad", s.document.name)
        assertEquals("Custom desc", s.document.description)
        assertEquals("Tester", s.document.author)

        s = accept(s, EditorCommand.SetMotionConfig(LayoutMotionConfig(gyroMode = GyroMode.TOGGLE, smoothing = 0.4f)))
        assertEquals(GyroMode.TOGGLE, s.document.motion.gyroMode)
    }

    @Test
    fun uniqueIdGeneratorSanitizesAndHandlesCollisions() {
        val doc = baseDoc(listOf(WidgetDefaults.createDefaultWidget(baseDoc(), WidgetType.BUTTON, id = "btn")!!))
        assertEquals("btn_1", generateUniqueWidgetId(doc, "btn"))
        assertEquals("my_cool_pad", generateUniqueWidgetId(doc, "  My!! Cool  Pad__ "))
        assertEquals("widget", generateUniqueWidgetId(doc, "!!!"))

        val longPrefix = "a".repeat(80)
        val id1 = generateUniqueWidgetId(doc, longPrefix)
        assertEquals(LayoutValidator.MAX_ID_LENGTH, id1.length)
        val docWithLong = doc.copy(widgets = doc.widgets + WidgetDefaults.createDefaultWidget(doc, WidgetType.BUTTON, id = id1)!!)
        val id2 = generateUniqueWidgetId(docWithLong, longPrefix)
        assertEquals(LayoutValidator.MAX_ID_LENGTH, id2.length)
        assertTrue(id1 != id2)

        var rolling = baseDoc()
        val seen = HashSet<String>()
        repeat(30) {
            val id = generateUniqueWidgetId(rolling, "item")
            assertTrue(seen.add(id))
            rolling = rolling.copy(widgets = rolling.widgets + WidgetDefaults.createDefaultWidget(rolling, WidgetType.BUTTON, id = id)!!)
        }
    }

    @Test
    fun snapBoundsAlignAndDistributeHelpers() {
        assertEquals(0.25f, snapValue(0.24f, 0.05f), 1e-6f)
        assertEquals(0.24f, snapValue(0.24f, null), 1e-6f)
        assertEquals(0.24f, snapValue(0.24f, 0f), 1e-6f)
        assertEquals(0.02f, snapRect(NormalizedRect(-0.1f, 1.2f, 0.0f, 0.0f), step = 0.05f).w, 1e-6f)
        assertFalse(isRectWithinCanvas(NormalizedRect(0.9f, 0.1f, 0.2f, 0.2f)))
        assertTrue(isRectWithinCanvas(clampRectToCanvas(NormalizedRect(0.9f, 0.1f, 0.2f, 0.2f))))

        val w1 = WidgetDefaults.createDefaultWidget(baseDoc(), WidgetType.BUTTON, "w1", NormalizedRect(0.1f, 0.2f, 0.1f, 0.1f))!!
        val w2 = WidgetDefaults.createDefaultWidget(baseDoc(), WidgetType.BUTTON, "w2", NormalizedRect(0.4f, 0.5f, 0.1f, 0.1f))!!
        val w3 = WidgetDefaults.createDefaultWidget(baseDoc(), WidgetType.BUTTON, "w3", NormalizedRect(0.7f, 0.3f, 0.1f, 0.1f))!!
        var s = createInitialState(baseDoc(listOf(w1, w2, w3)))

        s = accept(s, EditorGeometry.alignLeft(s.document, listOf("w1")))
        assertEquals(0.0f, s.document.widgets[0].x, 1e-6f)
        s = undo(s)

        val ids = listOf("w1", "w2", "w3")
        s = accept(s, EditorGeometry.alignTop(s.document, ids))
        assertTrue(s.document.widgets.all { it.y == 0.2f })
        s = undo(s)
        assertEquals(0.5f, s.document.widgets[1].y, 1e-6f)

        s = accept(s, EditorGeometry.alignCenterHorizontal(s.document, ids))
        s = undo(s)
        s = accept(s, EditorGeometry.distributeHorizontal(s.document, ids))
        val xs = s.document.widgets.map { it.x }
        assertEquals(xs[1] - xs[0], xs[2] - xs[1], 1e-5f)
        s = accept(s, EditorGeometry.distributeVertical(s.document, ids))
        assertTrue(LayoutValidator.validate(s.document).isValid)
    }

    @Test
    fun actionCompatibilityRulesForAllWidgetTypes() {
        val macro = MacroDefinition(
            id = "m1",
            name = "Turbo",
            steps = listOf(MacroStep(MacroStepType.PRESS, button = GamepadButtonId.A)),
        )
        var s = createInitialState(baseDoc().copy(macros = listOf(macro)))
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON))
        s = accept(s, EditorCommand.AddWidget(WidgetType.TRIGGER))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.DPAD))
        val (btnId, trigId, stickId, dpadId) = s.document.widgets.map { it.id }

        // BUTTON accepts GamepadButton, Macro, MotionSwitch, Recenter, reserved kinds, and null.
        val allowedOnButton = listOf(
            LayoutAction.GamepadButton(GamepadButtonId.B),
            LayoutAction.Macro("m1"),
            LayoutAction.MotionSwitch,
            LayoutAction.Recenter,
            LayoutAction.Key("Space"),
            LayoutAction.MouseButton("Left"),
            LayoutAction.MouseMove(1f, 2f),
            null,
        )
        for (action in allowedOnButton) {
            s = accept(s, EditorCommand.SetAction(btnId, action))
        }
        // BUTTON rejects Trigger and GamepadAxis.
        reject(s, EditorCommand.SetAction(btnId, LayoutAction.Trigger(TriggerTarget.LEFT)))
        reject(s, EditorCommand.SetAction(btnId, LayoutAction.GamepadAxis(TiltOutputAxis.LEFT_X)))

        // TRIGGER accepts only Trigger.
        s = accept(s, EditorCommand.SetAction(trigId, LayoutAction.Trigger(TriggerTarget.RIGHT)))
        reject(s, EditorCommand.SetAction(trigId, LayoutAction.GamepadButton(GamepadButtonId.A)))
        reject(s, EditorCommand.SetAction(trigId, LayoutAction.Macro("m1")))
        reject(s, EditorCommand.SetAction(trigId, null))

        // STICK and DPAD accept null only.
        s = accept(s, EditorCommand.SetAction(stickId, null))
        s = accept(s, EditorCommand.SetAction(dpadId, null))
        reject(s, EditorCommand.SetAction(stickId, LayoutAction.GamepadButton(GamepadButtonId.A)))
        reject(s, EditorCommand.SetAction(dpadId, LayoutAction.GamepadButton(GamepadButtonId.A)))
        reject(s, EditorCommand.SetAction(stickId, LayoutAction.Trigger(TriggerTarget.LEFT)))
        reject(s, EditorCommand.SetAction(dpadId, LayoutAction.MotionSwitch))

        // AddWidget rejects incompatible actions on STICK/DPAD/BUTTON.
        val badStick = LayoutWidget(
            id = "bad_stick",
            type = WidgetType.STICK,
            x = 0.2f,
            y = 0.2f,
            w = 0.15f,
            h = 0.15f,
            action = LayoutAction.GamepadButton(GamepadButtonId.A),
            stickOptions = StickOptions(target = StickTarget.RIGHT),
        )
        val badDpad = LayoutWidget(
            id = "bad_dpad",
            type = WidgetType.DPAD,
            x = 0.2f,
            y = 0.2f,
            w = 0.15f,
            h = 0.15f,
            action = LayoutAction.GamepadButton(GamepadButtonId.A),
            dpadOptions = DpadOptions(),
        )
        assertEquals(
            "That action can't be used on this control.",
            reject(s, EditorCommand.AddWidget(badStick)).message,
        )
        assertEquals(
            "That action can't be used on this control.",
            reject(s, EditorCommand.AddWidget(badDpad)).message,
        )

        // DuplicateWidget also rejects if a pre-existing widget carries an incompatible action.
        val legacyDoc = baseDoc(listOf(badDpad))
        val legacyState = createInitialState(legacyDoc)
        assertEquals(
            "That action can't be used on this control.",
            reject(legacyState, EditorCommand.DuplicateWidget("bad_dpad")).message,
        )
    }

    @Test
    fun plainLanguageRejectionMessages() {
        var s = createInitialState(baseDoc())
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.STICK))
        s = accept(s, EditorCommand.AddWidget(WidgetType.BUTTON, rect = NormalizedRect(0.2f, 0.2f, 0.1f, 0.1f)))
        s = accept(s, EditorCommand.AddWidget(WidgetType.TRIGGER))
        val rightStickId = s.document.widgets[1].id
        val btnId = s.document.widgets[2].id
        val trigId = s.document.widgets[3].id

        assertEquals(
            "Only one stick can be assigned to each side.",
            reject(s, EditorCommand.SetStickOptions(rightStickId, StickOptions(target = StickTarget.LEFT))).message,
        )
        assertEquals(
            "Triggers need a trigger action.",
            reject(s, EditorCommand.SetAction(trigId, null)).message,
        )
        assertEquals(
            "That control would go outside the screen.",
            reject(s, EditorCommand.MoveWidget(btnId, -0.1f, 0.2f)).message,
        )
        assertEquals(
            "That control would go outside the screen.",
            reject(s, EditorCommand.MoveWidget(btnId, 0.95f, 0.2f)).message,
        )
        assertEquals(
            "That control is too small.",
            reject(s, EditorCommand.ResizeWidget(btnId, w = 0.01f, h = 0.1f)).message,
        )
        assertEquals(
            "Another control already uses that ID.",
            reject(s, EditorCommand.DuplicateWidget(btnId, newId = btnId)).message,
        )
        assertEquals(
            "Please enter a valid layout name and description.",
            reject(s, EditorCommand.SetMeta("   ", "desc")).message,
        )
        assertEquals(
            "Please enter a valid layout name and description.",
            reject(s, EditorCommand.SetMeta("Valid", "d".repeat(201))).message,
        )
        assertEquals(
            "That action can't be used on this control.",
            reject(s, EditorCommand.SetAction(rightStickId, LayoutAction.GamepadButton(GamepadButtonId.A))).message,
        )
        // Fallback for other validation errors.
        assertEquals(
            "That change couldn't be applied.",
            reject(s, EditorCommand.SetMotionConfig(LayoutMotionConfig(smoothing = 2.0f))).message,
        )

        // Too many widgets.
        var full = createInitialState(baseDoc())
        repeat(LayoutValidator.MAX_WIDGETS) {
            full = accept(full, EditorCommand.AddWidget(WidgetType.BUTTON))
        }
        assertEquals(
            "This layout already has the maximum number of controls.",
            reject(full, EditorCommand.AddWidget(WidgetType.BUTTON)).message,
        )
    }

    @Test
    fun setHardwareBindingsSupportsUndoRedoAndRejectsInvalid() {
        val initial = createInitialState(baseDoc())
        val binding = io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding(
            keyCode = io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist.KEYCODE_VOLUME_UP,
            label = "Vol Up",
            action = LayoutAction.GamepadButton(GamepadButtonId.RB),
        )
        val updated = accept(initial, EditorCommand.SetHardwareBindings(listOf(binding)))
        assertEquals(listOf(binding), updated.document.hardwareBindings)
        assertTrue(updated.canUndo)

        val undone = undo(updated)
        assertTrue(undone.document.hardwareBindings.isEmpty())
        val redone = redo(undone)
        assertEquals(listOf(binding), redone.document.hardwareBindings)

        // Rejects system key
        val bad = binding.copy(keyCode = 26)
        assertEquals(
            "That system button can't be bound.",
            reject(initial, EditorCommand.SetHardwareBindings(listOf(bad))).message,
        )
    }

    @Test
    fun multiSelectMoveDeleteAlignDistributeMirrorScaleMenuAndAutoVariant() {
        val w1 = LayoutWidget("b1", WidgetType.BUTTON, 0.10f, 0.20f, 0.10f, 0.10f, action = LayoutAction.GamepadButton(GamepadButtonId.A))
        val w2 = LayoutWidget("b2", WidgetType.BUTTON, 0.30f, 0.40f, 0.10f, 0.10f, action = LayoutAction.GamepadButton(GamepadButtonId.B))
        val w3 = LayoutWidget("b3", WidgetType.BUTTON, 0.70f, 0.60f, 0.10f, 0.10f, action = LayoutAction.GamepadButton(GamepadButtonId.X))
        val autoDoc = LayoutDocument(
            id = "auto_edit",
            name = "Auto Edit",
            orientation = io.github.adyan5786.phantompad.core.layout.LayoutOrientation.AUTO,
            widgets = listOf(w1, w2, w3),
            landscapeVariant = io.github.adyan5786.phantompad.core.layout.LayoutVariant(
                widgets = listOf(
                    LayoutWidget("lb1", WidgetType.BUTTON, 0.20f, 0.20f, 0.10f, 0.10f, action = LayoutAction.GamepadButton(GamepadButtonId.Y)),
                ),
            ),
        )

        var s = createInitialState(autoDoc)
        s = LayoutEditor.toggleSelectWidget(s, "b1")
        s = LayoutEditor.toggleSelectWidget(s, "b2")
        assertEquals(setOf("b1", "b2"), s.selectedIds)
        assertEquals("b2", s.selectedWidgetId)

        // Distribute requires >= 3 widgets
        reject(s, EditorCommand.DistributeWidgets(s.selectedIds, DistributionAxis.HORIZONTAL))

        // Align 2 selected widgets (LEFT) in a single undo step
        val undoBeforeAlign = s.undoStack.size
        s = (LayoutEditor.alignSelected(s, AlignmentKind.LEFT) as EditorResult.Accepted).state
        assertEquals(0.10f, s.document.widgets[0].x, 1e-5f)
        assertEquals(0.10f, s.document.widgets[1].x, 1e-5f)
        assertEquals(undoBeforeAlign + 1, s.undoStack.size)
        s = undo(s)
        assertEquals(0.30f, s.document.widgets[1].x, 1e-5f)

        // Toggle b3 in and distribute horizontally
        s = LayoutEditor.toggleSelectWidget(s, "b3")
        s = (LayoutEditor.distributeSelected(s, DistributionAxis.HORIZONTAL) as EditorResult.Accepted).state
        assertEquals(0.10f, s.document.widgets[0].x, 1e-5f)
        assertEquals(0.40f, s.document.widgets[1].x, 1e-5f)
        assertEquals(0.70f, s.document.widgets[2].x, 1e-5f)

        // Group move with coalesceKey folds into 1 undo step
        val undoBeforeMove = s.undoStack.size
        s = (LayoutEditor.moveSelected(s, 0.02f, 0.0f, coalesceKey = "drag_grp") as EditorResult.Accepted).state
        s = (LayoutEditor.moveSelected(s, 0.03f, 0.0f, coalesceKey = "drag_grp") as EditorResult.Accepted).state
        assertEquals(undoBeforeMove + 1, s.undoStack.size)
        assertEquals(0.15f, s.document.widgets[0].x, 1e-5f)
        assertEquals(0.45f, s.document.widgets[1].x, 1e-5f)
        assertEquals(0.75f, s.document.widgets[2].x, 1e-5f)

        // controlScale with coalesceKey & validation
        val undoBeforeScale = s.undoStack.size
        s = (LayoutEditor.setControlScale(s, 1.10f, coalesceKey = "scale") as EditorResult.Accepted).state
        s = (LayoutEditor.setControlScale(s, 1.20f, coalesceKey = "scale") as EditorResult.Accepted).state
        assertEquals(undoBeforeScale + 1, s.undoStack.size)
        assertEquals(1.20f, s.document.controlScale, 1e-5f)
        assertTrue(LayoutEditor.setControlScale(s, 1.50f) is EditorResult.Rejected)

        // menuPosition with coalesceKey & validation
        s = (LayoutEditor.setMenuPosition(s, io.github.adyan5786.phantompad.core.layout.NormalizedPoint(0.25f, 0.90f), coalesceKey = "mp") as EditorResult.Accepted).state
        s = (LayoutEditor.setMenuPosition(s, io.github.adyan5786.phantompad.core.layout.NormalizedPoint(0.30f, 0.90f), coalesceKey = "mp") as EditorResult.Accepted).state
        assertEquals(0.30f, s.document.menuPosition!!.x, 1e-5f)
        assertTrue(LayoutEditor.setMenuPosition(s, io.github.adyan5786.phantompad.core.layout.NormalizedPoint(1.2f, 0.5f)) is EditorResult.Rejected)

        // Mirror layout flips portrait, landscapeVariant, and menuPosition
        s = (LayoutEditor.mirrorLayout(s) as EditorResult.Accepted).state
        assertEquals(0.70f, s.document.menuPosition!!.x, 1e-5f)
        assertEquals(0.70f, s.document.landscapeVariant!!.widgets[0].x, 1e-5f)

        // Switch to LANDSCAPE variant and edit independently
        s = LayoutEditor.setActiveVariant(s, EditorVariant.LANDSCAPE)
        assertTrue(s.selectedIds.isEmpty())
        s = LayoutEditor.selectWidget(s, "lb1")
        s = (LayoutEditor.moveSelected(s, -0.10f, 0.0f) as EditorResult.Accepted).state
        assertEquals(0.60f, s.document.landscapeVariant!!.widgets[0].x, 1e-5f)
        // SetMenuPosition in LANDSCAPE updates landscapeVariant.menuPosition only
        s = (LayoutEditor.setMenuPosition(s, io.github.adyan5786.phantompad.core.layout.NormalizedPoint(0.50f, 0.05f)) as EditorResult.Accepted).state
        assertEquals(0.50f, s.document.landscapeVariant!!.menuPosition!!.x, 1e-5f)
        assertEquals(0.70f, s.document.menuPosition!!.x, 1e-5f)

        // Switch back to PORTRAIT and group delete selected
        s = LayoutEditor.setActiveVariant(s, EditorVariant.PORTRAIT)
        s = LayoutEditor.toggleSelectWidget(s, "b1")
        s = LayoutEditor.toggleSelectWidget(s, "b2")
        s = (LayoutEditor.deleteSelected(s) as EditorResult.Accepted).state
        assertEquals(1, s.document.widgets.size)
        assertEquals("b3", s.document.widgets[0].id)
        assertTrue(s.selectedIds.isEmpty())
        s = undo(s)
        assertEquals(3, s.document.widgets.size)
    }
}
