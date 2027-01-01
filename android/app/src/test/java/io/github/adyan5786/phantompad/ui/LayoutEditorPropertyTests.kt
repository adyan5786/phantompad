package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.ResponseCurveType
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickDeadzoneShape
import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.layout.ButtonInputMode
import io.github.adyan5786.phantompad.core.layout.ButtonOptions
import io.github.adyan5786.phantompad.core.layout.DpadOptions
import io.github.adyan5786.phantompad.core.layout.GamepadButtonId
import io.github.adyan5786.phantompad.core.layout.ILayoutStore
import io.github.adyan5786.phantompad.core.layout.LayoutAction
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutMotionConfig
import io.github.adyan5786.phantompad.core.layout.LayoutSaveResult
import io.github.adyan5786.phantompad.core.layout.LayoutTransform
import io.github.adyan5786.phantompad.core.layout.LayoutWidget
import io.github.adyan5786.phantompad.core.layout.NormalizedRect
import io.github.adyan5786.phantompad.core.layout.ResponseCurveSpec
import io.github.adyan5786.phantompad.core.layout.StickOptions
import io.github.adyan5786.phantompad.core.layout.TouchpadOptions
import io.github.adyan5786.phantompad.core.layout.TriggerOptions
import io.github.adyan5786.phantompad.core.layout.WidgetType
import io.github.adyan5786.phantompad.core.layout.WidgetVisibilitySpec
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.protocol.KeyboardAction
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import io.github.adyan5786.phantompad.motion.LayoutMotionStore
import io.github.adyan5786.phantompad.motion.MotionPrefStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutEditorPropertyTests {

    private class FakeLayoutStore(initial: List<LayoutDocument> = emptyList()) : ILayoutStore {
        val docs = LinkedHashMap<String, LayoutDocument>().apply {
            for (d in initial) put(d.id, d)
        }
        override fun listUserLayouts(): List<LayoutDocument> = docs.values.toList()
        override fun load(id: String): LayoutDocument? = docs[id]
        override fun save(document: LayoutDocument): LayoutSaveResult {
            docs[document.id] = document
            return LayoutSaveResult.Success(document)
        }
        override fun rename(id: String, newName: String, takenNamesLower: Set<String>): LayoutSaveResult =
            LayoutSaveResult.Failure("unsupported")
        override fun delete(id: String): Boolean = docs.remove(id) != null
    }

    private class FakeMotionPrefStore : MotionPrefStore {
        private val map = HashMap<String, Any>()
        override fun getString(key: String, default: String?): String? = map[key] as? String ?: default
        override fun getFloat(key: String, default: Float): Float = map[key] as? Float ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun contains(key: String): Boolean = map.containsKey(key)
        override fun putString(key: String, value: String) { map[key] = value }
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private fun sampleDoc(): LayoutDocument = LayoutDocument(
        id = "prop_doc",
        name = "Prop Doc",
        widgets = listOf(
            LayoutWidget(
                id = "btn_a",
                type = WidgetType.BUTTON,
                x = 0.70f,
                y = 0.50f,
                w = 0.10f,
                h = 0.14f,
                label = "A",
                action = LayoutAction.GamepadButton(GamepadButtonId.A),
                buttonOptions = ButtonOptions(mode = ButtonInputMode.HOLD),
            ),
            LayoutWidget(
                id = "trig_l",
                type = WidgetType.TRIGGER,
                x = 0.08f,
                y = 0.08f,
                w = 0.16f,
                h = 0.12f,
                label = "LT",
                action = LayoutAction.Trigger(TriggerTarget.LEFT),
                triggerOptions = TriggerOptions(),
            ),
            LayoutWidget(
                id = "stick_l",
                type = WidgetType.STICK,
                x = 0.10f,
                y = 0.50f,
                w = 0.18f,
                h = 0.30f,
                label = "L",
                stickOptions = StickOptions(target = StickTarget.LEFT, originMode = StickOriginMode.FIXED),
            ),
            LayoutWidget(
                id = "stick_r",
                type = WidgetType.STICK,
                x = 0.52f,
                y = 0.50f,
                w = 0.18f,
                h = 0.30f,
                label = "R",
                stickOptions = StickOptions(target = StickTarget.RIGHT, originMode = StickOriginMode.FIXED),
            ),
            LayoutWidget(
                id = "dpad",
                type = WidgetType.DPAD,
                x = 0.30f,
                y = 0.55f,
                w = 0.16f,
                h = 0.28f,
                label = "D",
                dpadOptions = DpadOptions(),
            ),
        ),
    )

    @Test
    fun smallWidgetInnerCenterStartsMoveOuterCornerStartsResizeAndEdgeHandlesHide() {
        val smallRect = RectZone(left = 200f, top = 200f, right = 256f, bottom = 256f) // 56x56 px (1x density)
        val bounds = RectZone(0f, 0f, 1000f, 500f)

        val handles = handlePositionsForRect(
            rect = smallRect,
            safeBounds = bounds,
            outsetPx = 6f,
            minEdgeWidthPx = 100f,
            minEdgeHeightPx = 72f,
            handleRadiusPx = 5.5f,
        )
        assertEquals(4, handles.size)
        assertTrue(handles.all {
            it.handle in setOf(
                ResizeHandle.TOP_LEFT,
                ResizeHandle.TOP_RIGHT,
                ResizeHandle.BOTTOM_RIGHT,
                ResizeHandle.BOTTOM_LEFT,
            )
        })

        // Center tap must return null so Move wins.
        val centerHit = hitTestResizeHandle(
            px = 228f,
            py = 228f,
            widgetRect = smallRect,
            touchRadiusPx = 24f,
            safeBounds = bounds,
            outsetPx = 6f,
            minEdgeWidthPx = 100f,
            minEdgeHeightPx = 72f,
            handleRadiusPx = 5.5f,
        )
        assertNull(centerHit)

        // Outer corner drag must hit BOTTOM_RIGHT.
        val cornerHit = hitTestResizeHandle(
            px = 262f,
            py = 262f,
            widgetRect = smallRect,
            touchRadiusPx = 24f,
            safeBounds = bounds,
            outsetPx = 6f,
            minEdgeWidthPx = 100f,
            minEdgeHeightPx = 72f,
            handleRadiusPx = 5.5f,
        )
        assertEquals(ResizeHandle.BOTTOM_RIGHT, cornerHit)
    }

    @Test
    fun commonPropertiesSupportAllColorTokensAndTwelveIconsPlusNone() {
        assertEquals(8, EDITOR_COLOR_TOKENS.size)
        assertEquals(13, EDITOR_ICON_OPTIONS.size) // None + 12 icons
        assertEquals(null, EDITOR_ICON_OPTIONS.first().iconId)

        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        assertTrue(vm.setLabel("btn_a", "Jump"))
        assertTrue(vm.setOpacity("btn_a", 0.65f))
        assertTrue(vm.setHitPadding("btn_a", 0.08f))
        assertTrue(vm.setColorToken("btn_a", "magenta"))
        assertTrue(vm.setIconId("btn_a", ControllerIcons.SHAPE_CROSS))

        val w = vm.document.widgets.first { it.id == "btn_a" }
        assertEquals("Jump", w.label)
        assertEquals(0.65f, w.opacity, 1e-4f)
        assertEquals(0.08f, w.hitPadding, 1e-4f)
        assertEquals("magenta", w.colorToken)
        assertEquals(ControllerIcons.SHAPE_CROSS, w.iconId)

        assertTrue(vm.setIconId("btn_a", null))
        assertNull(vm.document.widgets.first { it.id == "btn_a" }.iconId)
    }

    @Test
    fun widgetTypeActionsAndOptionsWorkAndStickCollisionRejects() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        vm.openPropertySheet()

        // Supported button actions include GamepadButton, MotionSwitch, TiltSwitch, Recenter, Key, MouseButton, MouseMove.
        assertEquals(7, SupportedButtonActionKind.entries.size)

        // BUTTON: chord, MotionSwitch, Recenter, Key, MouseButton, MouseMove, Guide, toggle
        assertTrue(vm.setAction("btn_a", LayoutAction.GamepadButton(GamepadButtonId.GUIDE)))
        assertTrue(vm.setAction("btn_a", LayoutAction.Key(PcKeyCode.MEDIA_PLAY_PAUSE.name, listOf("CTRL"))))
        assertTrue(vm.setAction("btn_a", LayoutAction.MouseButton("RIGHT")))
        assertTrue(vm.setAction("btn_a", LayoutAction.MouseMove(5f, -3f)))
        assertTrue(vm.setAction("btn_a", LayoutAction.GamepadButton(GamepadButtonId.A, listOf(GamepadButtonId.LB))))
        assertTrue(vm.setAction("btn_a", LayoutAction.MotionSwitch))
        assertTrue(vm.setAction("btn_a", LayoutAction.Recenter))
        assertTrue(vm.setButtonOptions("btn_a", ButtonOptions(ButtonInputMode.TOGGLE)))
        val btn = vm.document.widgets.first { it.id == "btn_a" }
        assertEquals(LayoutAction.Recenter, btn.action)
        assertEquals(ButtonInputMode.TOGGLE, btn.buttonOptions?.mode)

        // TRIGGER: target, mode, axis, deadzone
        assertTrue(vm.setAction("trig_l", LayoutAction.Trigger(TriggerTarget.RIGHT)))
        assertTrue(vm.setTriggerOptions("trig_l", TriggerOptions(TriggerMode.SLIDER, SliderAxis.VERTICAL_UP, 0.15f)))
        val trig = vm.document.widgets.first { it.id == "trig_l" }
        assertEquals(LayoutAction.Trigger(TriggerTarget.RIGHT), trig.action)
        assertEquals(TriggerMode.SLIDER, trig.triggerOptions?.mode)

        // STICK: non-null action rejected; target collision rejected leaving state unchanged
        val beforeStickAction = vm.state
        assertFalse(vm.setAction("stick_l", LayoutAction.Recenter))
        assertEquals(beforeStickAction, vm.state)
        assertNotNull(vm.propertyErrorMessage)

        val beforeCollision = vm.state
        assertFalse(vm.setStickOptions("stick_l", StickOptions(target = StickTarget.RIGHT)))
        assertEquals(beforeCollision, vm.state)
        assertEquals("Only one stick can be assigned to each side.", vm.propertyErrorMessage)

        // STICK valid options + touch zone reset
        assertTrue(
            vm.setStickOptions(
                "stick_l",
                StickOptions(
                    target = StickTarget.LEFT,
                    originMode = StickOriginMode.FLOATING,
                    touchZone = NormalizedRect(0.02f, 0.40f, 0.35f, 0.50f),
                    travelRadius = 0.12f,
                    deadzone = 0.15f,
                    curve = ResponseCurveSpec(ResponseCurveType.EXPO, 2.0f),
                    outerClamp = 0.9f,
                ),
            ),
        )
        assertTrue(vm.resetStickTouchZone("stick_l"))
        assertNull(vm.document.widgets.first { it.id == "stick_l" }.stickOptions?.touchZone)

        // DPAD options
        assertTrue(vm.setDpadOptions("dpad", DpadOptions(deadzoneRatio = 0.25f, angularHysteresisDeg = 10f, radialHysteresisRatio = 0.2f)))
        assertEquals(0.25f, vm.document.widgets.first { it.id == "dpad" }.dpadOptions?.deadzoneRatio)
    }

    @Test
    fun visibleWhenMotionConfigAndD045OverrideClearing() {
        val doc = sampleDoc()
        val store = FakeLayoutStore(listOf(doc))
        val motionStore = LayoutMotionStore(FakeMotionPrefStore())
        motionStore.saveOverride(doc.id, MotionConfig(gyroMode = GyroMode.HOLD, sensitivityX = 2.0f))
        assertNotNull(motionStore.getOverride(doc.id))

        val vm = LayoutEditorViewModel(doc, store, motionStore = motionStore)

        // Save without changing motion -> override stays intact.
        assertTrue(vm.setLabel("btn_a", "Confirm"))
        assertTrue(vm.save())
        assertNotNull(motionStore.getOverride(doc.id))

        // Set visibleWhen and change motion -> override is cleared on save.
        val spec = WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, gyroModes = listOf(GyroMode.TOGGLE))
        assertTrue(vm.setVisibleWhen("btn_a", spec))
        assertTrue(vm.setMotionConfig(LayoutMotionConfig(gyroMode = GyroMode.TOGGLE, sensitivityX = 1.5f)))
        assertTrue(vm.save())
        assertNull(motionStore.getOverride(doc.id))
        assertEquals(spec, vm.document.widgets.first { it.id == "btn_a" }.visibleWhen)
    }

    @Test
    fun sliderAndTouchZoneCoalesceIntoSingleUndoStepAndTestModeResetsState() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))

        val opKey = vm.nextSliderCoalesceKey("opacity_btn_a")
        assertTrue(vm.setOpacity("btn_a", 0.9f, coalesceKey = opKey))
        assertTrue(vm.setOpacity("btn_a", 0.7f, coalesceKey = opKey))
        assertTrue(vm.setOpacity("btn_a", 0.5f, coalesceKey = opKey))
        assertEquals(1, vm.state.undoStack.size)

        vm.beginTouchZoneResizeGesture("stick_l", ResizeHandle.BOTTOM_RIGHT, NormalizedRect(0.05f, 0.45f, 0.28f, 0.40f))
        assertTrue(vm.resizeActiveTouchZone(0.04f, 0.04f))
        assertTrue(vm.resizeActiveTouchZone(0.08f, 0.06f))
        vm.endGesture()
        assertEquals(2, vm.state.undoStack.size)

        vm.openPropertySheet()
        vm.toggleTestMode()
        assertTrue(vm.isTestMode)
        assertFalse(vm.showPropertySheet)
        assertFalse(vm.showAddPalette)

        vm.openPropertySheet()
        assertFalse(vm.showPropertySheet) // Blocked while in Test mode

        vm.exitTestMode()
        assertFalse(vm.isTestMode)
    }

    @Test
    fun editorPlayAndTestModeShareExactRectanglesForHeavilyOverlappingWidgets() {
        val bounds = RectZone(0f, 0f, 1200f, 600f)
        val doc = LayoutDocument(
            id = "overlap_parity",
            name = "Overlap Parity",
            widgets = listOf(
                LayoutWidget("b1", WidgetType.BUTTON, 0.25f, 0.30f, 0.16f, 0.20f, label = "A", action = LayoutAction.GamepadButton(GamepadButtonId.A)),
                LayoutWidget("b2", WidgetType.BUTTON, 0.26f, 0.30f, 0.16f, 0.20f, label = "B", action = LayoutAction.GamepadButton(GamepadButtonId.B)),
            ),
        )
        val editorLayout = buildEditorWidgetLayout(doc, bounds)
        val playLayout = LayoutTransform.buildFromDocument(doc, bounds, defaultHitPadPx = 0f)
        val testLayout = LayoutTransform.buildFromDocument(doc, bounds, defaultHitPadPx = 0f)
            .filterVisible(doc.motion.toMotionConfig())

        assertEquals(2, editorLayout.visuals.size)
        assertEquals(editorLayout.visuals.size, playLayout.visuals.size)
        assertEquals(editorLayout.visuals.size, testLayout.visuals.size)
        for (i in editorLayout.visuals.indices) {
            assertEquals(editorLayout.visuals[i].shape, playLayout.visuals[i].shape)
            assertEquals(editorLayout.visuals[i].shape, testLayout.visuals[i].shape)
        }
        assertTrue(LayoutTransform.isHeavilyOverlapped(doc.widgets[0], doc.widgets))
        assertTrue(LayoutTransform.isHeavilyOverlapped(doc.widgets[1], doc.widgets))
    }

    @Test
    fun touchpadAddConfigurePcControlHintAndVolumeKeyGating() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        assertFalse(hasPcInputControls(vm.document))

        assertTrue(vm.addWidget(WidgetType.TOUCHPAD))
        val tpId = vm.selectedWidgetId!!
        assertTrue(vm.setTouchpadOptions(tpId, TouchpadOptions(sensitivity = 2.5f, tapToClick = false, twoFingerScroll = true, invertScroll = true)))
        val tp = vm.document.widgets.first { it.id == tpId }
        assertEquals(WidgetType.TOUCHPAD, tp.type)
        assertEquals(2.5f, tp.touchpadOptions?.sensitivity)
        assertEquals(false, tp.touchpadOptions?.tapToClick)
        assertEquals(true, tp.touchpadOptions?.invertScroll)
        assertTrue(hasPcInputControls(vm.document))

        // Hitbox parity for TOUCHPAD between editor and play
        val bounds = RectZone(0f, 0f, 1200f, 600f)
        val edLayout = buildEditorWidgetLayout(vm.document, bounds)
        val playLayout = LayoutTransform.buildFromDocument(vm.document, bounds, defaultHitPadPx = 0f)
        assertEquals(edLayout.widgets.last().hitShape, playLayout.widgets.last().hitShape)
    }

    @Test
    fun hardwareBindingsEditorUndoRedoAndUnboundVolumePassThrough() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        val volUpBinding = io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding(
            keyCode = 24,
            label = "Volume Up",
            action = LayoutAction.GamepadButton(GamepadButtonId.RB),
        )
        assertTrue(vm.upsertHardwareBinding(volUpBinding))
        assertEquals(listOf(volUpBinding), vm.document.hardwareBindings)
        assertTrue(vm.canUndo)

        // Update existing binding
        val updated = volUpBinding.copy(action = LayoutAction.Key("SPACE"))
        assertTrue(vm.upsertHardwareBinding(updated))
        assertEquals(listOf(updated), vm.document.hardwareBindings)
        assertTrue(hasPcInputControls(vm.document))

        // Undo & remove
        vm.undo()
        assertEquals(listOf(volUpBinding), vm.document.hardwareBindings)
        assertTrue(vm.removeHardwareBinding(24))
        assertTrue(vm.document.hardwareBindings.isEmpty())

        // Bound Volume Up is dispatched as LayoutBinding
        val layoutDecision = io.github.adyan5786.phantompad.resolveControllerKeyDispatch(
            androidKeyCode = 24,
            androidAction = 0,
            repeatCount = 0,
            activeBindings = listOf(volUpBinding),
            isConnected = true,
            isControllerActive = true,
        )
        assertEquals(io.github.adyan5786.phantompad.ControllerKeyDispatch.LayoutBinding(24, isDown = true), layoutDecision)

        // Repeat on bound key is consumed
        val repeatDecision = io.github.adyan5786.phantompad.resolveControllerKeyDispatch(
            androidKeyCode = 24,
            androidAction = 0,
            repeatCount = 1,
            activeBindings = listOf(volUpBinding),
            isConnected = true,
            isControllerActive = true,
        )
        assertEquals(io.github.adyan5786.phantompad.ControllerKeyDispatch.ConsumeRepeat, repeatDecision)

        // Unbound Volume Down passes through to Android volume (no global override)
        val unboundVolumeDecision = io.github.adyan5786.phantompad.resolveControllerKeyDispatch(
            androidKeyCode = 25,
            androidAction = 0,
            repeatCount = 0,
            activeBindings = listOf(volUpBinding),
            isConnected = true,
            isControllerActive = true,
        )
        assertEquals(io.github.adyan5786.phantompad.ControllerKeyDispatch.PassThrough, unboundVolumeDecision)

        // Unbound non-volume key or inactive controller passes through
        assertEquals(
            io.github.adyan5786.phantompad.ControllerKeyDispatch.PassThrough,
            io.github.adyan5786.phantompad.resolveControllerKeyDispatch(
                androidKeyCode = 102,
                androidAction = 0,
                repeatCount = 0,
                activeBindings = listOf(volUpBinding),
                isConnected = true,
                isControllerActive = true,
            ),
        )
        assertEquals(
            io.github.adyan5786.phantompad.ControllerKeyDispatch.PassThrough,
            io.github.adyan5786.phantompad.resolveControllerKeyDispatch(
                androidKeyCode = 24,
                androidAction = 0,
                repeatCount = 0,
                activeBindings = listOf(volUpBinding),
                isConnected = false,
                isControllerActive = false,
            ),
        )

        // Narrow portrait editor uses 2-row top bar; landscape stays single row
        assertTrue(useTwoRowEditorTopBar(360))
        assertTrue(useTwoRowEditorTopBar(412))
        assertFalse(useTwoRowEditorTopBar(600))
        assertFalse(useTwoRowEditorTopBar(840))
    }

    @Test
    fun stickDeadzoneShapeAndOuterDeadzoneCoalesceUndoRedo() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        val base = vm.document.widgets.first { it.id == "stick_l" }.stickOptions!!

        assertTrue(vm.setStickOptions("stick_l", base.copy(deadzoneShape = StickDeadzoneShape.AXIAL)))
        assertEquals(StickDeadzoneShape.AXIAL, vm.document.widgets.first { it.id == "stick_l" }.stickOptions?.deadzoneShape)

        val key = vm.nextSliderCoalesceKey("stick_odz_stick_l")
        val updated = vm.document.widgets.first { it.id == "stick_l" }.stickOptions!!
        assertTrue(vm.setStickOptions("stick_l", updated.copy(outerDeadzone = 0.10f), coalesceKey = key))
        assertTrue(vm.setStickOptions("stick_l", updated.copy(outerDeadzone = 0.25f), coalesceKey = key))
        assertEquals(2, vm.state.undoStack.size)
        assertEquals(0.25f, vm.document.widgets.first { it.id == "stick_l" }.stickOptions?.outerDeadzone ?: -1f, 1e-4f)

        vm.undo()
        assertEquals(0.0f, vm.document.widgets.first { it.id == "stick_l" }.stickOptions?.outerDeadzone ?: -1f, 1e-4f)
        vm.redo()
        assertEquals(0.25f, vm.document.widgets.first { it.id == "stick_l" }.stickOptions?.outerDeadzone ?: -1f, 1e-4f)
    }

    @Test
    fun triggerStickyAndHairTriggerThresholdCoalesceUndoRedo() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))
        val base = vm.document.widgets.first { it.id == "trig_l" }.triggerOptions!!

        assertTrue(vm.setTriggerOptions("trig_l", base.copy(mode = TriggerMode.SLIDER, sticky = true)))
        val afterSticky = vm.document.widgets.first { it.id == "trig_l" }.triggerOptions!!
        assertTrue(afterSticky.sticky)

        val key = vm.nextSliderCoalesceKey("trig_hair_trig_l")
        assertTrue(vm.setTriggerOptions("trig_l", afterSticky.copy(hairTriggerThreshold = 0.50f), coalesceKey = key))
        assertTrue(vm.setTriggerOptions("trig_l", afterSticky.copy(hairTriggerThreshold = 0.30f), coalesceKey = key))
        assertEquals(2, vm.state.undoStack.size)
        assertEquals(0.30f, vm.document.widgets.first { it.id == "trig_l" }.triggerOptions?.hairTriggerThreshold ?: -1f, 1e-4f)

        vm.undo()
        assertEquals(1.0f, vm.document.widgets.first { it.id == "trig_l" }.triggerOptions?.hairTriggerThreshold ?: -1f, 1e-4f)
        vm.redo()
        assertEquals(0.30f, vm.document.widgets.first { it.id == "trig_l" }.triggerOptions?.hairTriggerThreshold ?: -1f, 1e-4f)
    }

    @Test
    fun buttonTiltSwitchSetsDefaultVisibleWhenPreservesCustomAndUndoesInOneStep() {
        val doc = sampleDoc()
        val vm = LayoutEditorViewModel(doc, FakeLayoutStore(listOf(doc)))

        // Assigning TiltSwitch when visibleWhen is null sets { motionOutput: STICK, tiltEnabled: true } in 1 undo step.
        assertTrue(vm.setAction("btn_a", LayoutAction.TiltSwitch))
        val afterTilt = vm.document.widgets.first { it.id == "btn_a" }
        assertEquals(LayoutAction.TiltSwitch, afterTilt.action)
        assertEquals(
            WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, tiltEnabled = true),
            afterTilt.visibleWhen,
        )
        assertEquals(1, vm.state.undoStack.size)

        vm.undo()
        val undone = vm.document.widgets.first { it.id == "btn_a" }
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.A), undone.action)
        assertNull(undone.visibleWhen)

        // Existing non-null visibleWhen is preserved.
        val customVis = WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, motionActive = true)
        assertTrue(vm.setVisibleWhen("btn_a", customVis))
        assertTrue(vm.setAction("btn_a", LayoutAction.TiltSwitch))
        assertEquals(customVis, vm.document.widgets.first { it.id == "btn_a" }.visibleWhen)

        // Palette choice TILT includes Toggle mode and default tilt visibleWhen.
        assertTrue(vm.addButton(ButtonPaletteChoice.TILT))
        val added = vm.document.widgets.first { it.id == vm.selectedWidgetId }
        assertEquals(LayoutAction.TiltSwitch, added.action)
        assertEquals(ButtonInputMode.TOGGLE, added.buttonOptions?.mode)
        assertEquals(
            WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, tiltEnabled = true),
            added.visibleWhen,
        )
    }

    @Test
    fun wideTriggerDefaultsToHorizontalRightSliderFillAxesAndLabelFit() {
        val wideTrigger = LayoutWidget(
            id = "lt",
            type = WidgetType.TRIGGER,
            x = 0.02f,
            y = 0.02f,
            w = 0.165f,
            h = 0.14f,
            label = "LT",
            action = LayoutAction.Trigger(TriggerTarget.LEFT),
            triggerOptions = TriggerOptions(mode = TriggerMode.BUTTON, axis = SliderAxis.VERTICAL_DOWN),
        )
        val switchedWide = triggerOptionsForModeSwitch(wideTrigger, wideTrigger.triggerOptions!!, TriggerMode.SLIDER)
        assertEquals(TriggerMode.SLIDER, switchedWide.mode)
        assertEquals(SliderAxis.HORIZONTAL_RIGHT, switchedWide.axis)

        val tallTrigger = wideTrigger.copy(w = 0.08f, h = 0.25f)
        val switchedTall = triggerOptionsForModeSwitch(tallTrigger, tallTrigger.triggerOptions!!, TriggerMode.SLIDER)
        assertEquals(TriggerMode.SLIDER, switchedTall.mode)
        assertEquals(SliderAxis.VERTICAL_DOWN, switchedTall.axis)

        // Directional sliderFillRect covers all 4 axes
        val r = RectZone(100f, 200f, 300f, 280f) // width=200, height=80
        val hr = sliderFillRect(r, SliderAxis.HORIZONTAL_RIGHT, 128)!!
        assertEquals(100f, hr.left, 0.01f)
        assertTrue(hr.right in 199f..201f)
        val hl = sliderFillRect(r, SliderAxis.HORIZONTAL_LEFT, 128)!!
        assertEquals(300f, hl.right, 0.01f)
        assertTrue(hl.left in 199f..201f)
        val vd = sliderFillRect(r, SliderAxis.VERTICAL_DOWN, 128)!!
        assertEquals(200f, vd.top, 0.01f)
        assertTrue(vd.bottom in 239f..241f)
        val vu = sliderFillRect(r, SliderAxis.VERTICAL_UP, 128)!!
        assertEquals(280f, vu.bottom, 0.01f)
        assertTrue(vu.top in 239f..241f)
        assertNull(sliderFillRect(r, SliderAxis.HORIZONTAL_RIGHT, 0))

        // Button label auto-fit shrinks wide multi-char labels to stay within maxWidthPx
        assertEquals(42f, fitLabelTextSizePx(baseSizePx = 42f, maxWidthPx = 78f, measuredWidthPx = 30f), 0.01f)
        val shrunk = fitLabelTextSizePx(baseSizePx = 42f, maxWidthPx = 78f, measuredWidthPx = 156f)
        assertEquals(21f, shrunk, 0.01f)
    }
}
