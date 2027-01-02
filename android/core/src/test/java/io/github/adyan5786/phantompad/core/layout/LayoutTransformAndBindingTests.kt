package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.ButtonWidget
import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.MultiTouchProcessor
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.SafeInsets
import io.github.adyan5786.phantompad.core.input.SliderAxis
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.input.TouchpadWidget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.input.TriggerWidget
import io.github.adyan5786.phantompad.core.input.WidgetColorRole
import io.github.adyan5786.phantompad.core.input.WidgetVisualKind
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.LandscapeRotation
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTransformAndBindingTests {

    @Test
    fun safeBoundsForRotationSwapsCutoutsAndGestureInsets() {
        val cutout = SafeInsets(left = 80f, top = 10f, right = 12f, bottom = 0f)
        val gestures = SafeInsets(left = 20f, top = 24f, right = 48f, bottom = 36f)

        val rot90 = LayoutTransform.safeBoundsForRotation(2400f, 1080f, cutout, gestures, 16f, LandscapeRotation.ROTATION_90)
        assertEquals(80f, rot90.left, 0.001f)
        assertEquals(24f, rot90.top, 0.001f)
        assertEquals(2400f - 48f, rot90.right, 0.001f)
        assertEquals(1080f - 36f, rot90.bottom, 0.001f)

        val rot270 = LayoutTransform.safeBoundsForRotation(2400f, 1080f, cutout, gestures, 16f, LandscapeRotation.ROTATION_270)
        assertEquals(48f, rot270.left, 0.001f)
        assertEquals(36f, rot270.top, 0.001f)
        assertEquals(2400f - 80f, rot270.right, 0.001f)
        assertEquals(1080f - 24f, rot270.bottom, 0.001f)
    }

    @Test
    fun normalizedRectToPixelsAndRotate180ArePureAndClampOutOfBounds() {
        val bounds = RectZone(100f, 20f, 2100f, 1020f)

        val normal = LayoutTransform.normalizedRectToPixels(0.1f, 0.2f, 0.25f, 0.3f, bounds)
        assertEquals(300f, normal.left, 0.001f)
        assertEquals(220f, normal.top, 0.001f)
        assertEquals(800f, normal.right, 0.001f)
        assertEquals(520f, normal.bottom, 0.001f)

        val flipped = LayoutTransform.rotateRect180(normal, bounds)
        assertEquals(bounds.right - 200f, flipped.right, 0.001f)
        assertEquals(bounds.bottom - 200f, flipped.bottom, 0.001f)
        assertEquals(normal.width, flipped.width, 0.001f)
        assertEquals(normal.height, flipped.height, 0.001f)

        // Out-of-bounds, oversized, negative, and NaN inputs clamp inside bounds without throwing
        val clampedNeg = LayoutTransform.normalizedRectToPixels(-0.5f, -0.5f, 0.2f, 0.2f, bounds)
        assertTrue(clampedNeg.left >= bounds.left && clampedNeg.top >= bounds.top)
        assertTrue(clampedNeg.right <= bounds.right && clampedNeg.bottom <= bounds.bottom)

        val clampedOver = LayoutTransform.normalizedRectToPixels(0.95f, 0.95f, 1.5f, 1.5f, bounds)
        assertEquals(bounds.left, clampedOver.left, 0.001f)
        assertEquals(bounds.top, clampedOver.top, 0.001f)
        assertEquals(bounds.right, clampedOver.right, 0.001f)
        assertEquals(bounds.bottom, clampedOver.bottom, 0.001f)

        val clampedNan = LayoutTransform.normalizedRectToPixels(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, -1f, bounds)
        assertTrue(clampedNan.left >= bounds.left && clampedNan.right <= bounds.right)
        assertTrue(clampedNan.top >= bounds.top && clampedNan.bottom <= bounds.bottom)
        assertTrue(clampedNan.width > 0f && clampedNan.height > 0f)
    }

    @Test
    fun circularWidgetUsesSmallerDimensionCenteredInRect() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val rect = RectZone(100f, 200f, 500f, 400f) // w=400, h=200
        val circle = LayoutTransform.inscribedCircle(rect, bounds)
        assertEquals(300f, circle.cx, 0.001f)
        assertEquals(300f, circle.cy, 0.001f)
        assertEquals(100f, circle.radius, 0.001f)
    }

    @Test
    fun heavyOverlapKeepsExactRawRectsAndOutOfScreenStillClamps() {
        val bounds = RectZone(0f, 0f, 1000f, 500f)
        val doc = LayoutDocument(
            id = "overlap_test",
            name = "Overlap",
            widgets = listOf(
                LayoutWidget("b1", WidgetType.BUTTON, 0.1f, 0.1f, 0.2f, 0.2f, label = "A", action = LayoutAction.GamepadButton(GamepadButtonId.A)),
                LayoutWidget("b2", WidgetType.BUTTON, 0.1f, 0.1f, 0.2f, 0.2f, label = "B", action = LayoutAction.GamepadButton(GamepadButtonId.B)),
                LayoutWidget("b3", WidgetType.BUTTON, 0.95f, 0.95f, 0.2f, 0.2f, label = "X", action = LayoutAction.GamepadButton(GamepadButtonId.X)),
            ),
        )
        val built = ControllerWidgetLayout.fromDocument(doc, bounds)
        assertEquals(3, built.visuals.size)

        val expectedOverlap = LayoutTransform.normalizedRectToPixels(0.1f, 0.1f, 0.2f, 0.2f, bounds)
        val r1 = built.visuals[0].shape as RectZone
        val r2 = built.visuals[1].shape as RectZone
        assertEquals(expectedOverlap, r1)
        assertEquals(expectedOverlap, r2)

        val r3 = built.visuals[2].shape as RectZone
        assertTrue(r3.left >= bounds.left && r3.right <= bounds.right)
        assertTrue(r3.top >= bounds.top && r3.bottom <= bounds.bottom)
        assertEquals(bounds.right, r3.right, 0.001f)
        assertEquals(bounds.bottom, r3.bottom, 0.001f)
    }

    @Test
    fun heavyOverlapHintChecksSingleOtherThresholdAndGuardsZeroArea() {
        val target = LayoutWidget("t", WidgetType.BUTTON, 0.2f, 0.2f, 0.2f, 0.2f, label = "A", action = LayoutAction.GamepadButton(GamepadButtonId.A))
        // Just under 85% overlap (width overlap = 0.168 / 0.2 = 0.84)
        val under85 = LayoutWidget("u", WidgetType.BUTTON, 0.232f, 0.2f, 0.2f, 0.2f, label = "B", action = LayoutAction.GamepadButton(GamepadButtonId.B))
        assertFalse(LayoutTransform.isHeavilyOverlapped(target, listOf(target, under85)))
        assertTrue(LayoutTransform.heavilyOverlappingWidgetIds(listOf(target, under85)).isEmpty())

        // Over 85% overlap by one widget (width overlap = 0.18 / 0.2 = 0.90)
        val over85 = LayoutWidget("o", WidgetType.BUTTON, 0.22f, 0.2f, 0.2f, 0.2f, label = "B", action = LayoutAction.GamepadButton(GamepadButtonId.B))
        assertTrue(LayoutTransform.isHeavilyOverlapped(target, listOf(target, over85)))
        assertEquals(setOf("t", "o"), LayoutTransform.heavilyOverlappingWidgetIds(listOf(target, over85)))

        // Split across two widgets each covering 50% (total 100%, each < 85%) -> no hint
        val leftHalf = LayoutWidget("l", WidgetType.BUTTON, 0.2f, 0.2f, 0.1f, 0.2f, label = "L", action = LayoutAction.GamepadButton(GamepadButtonId.LB))
        val rightHalf = LayoutWidget("r", WidgetType.BUTTON, 0.3f, 0.2f, 0.1f, 0.2f, label = "R", action = LayoutAction.GamepadButton(GamepadButtonId.RB))
        assertFalse(LayoutTransform.isHeavilyOverlapped(target, listOf(target, leftHalf, rightHalf)))
        // Note: leftHalf and rightHalf themselves are 100% covered by target, so target triggers hint for them.
        assertTrue(LayoutTransform.isHeavilyOverlapped(leftHalf, listOf(target, leftHalf, rightHalf)))

        // Zero-area guard -> never triggers hint or throws
        val zeroArea = LayoutWidget("z", WidgetType.BUTTON, 0.2f, 0.2f, 0f, 0.2f, label = "Z", action = LayoutAction.GamepadButton(GamepadButtonId.Y))
        assertFalse(LayoutTransform.isHeavilyOverlapped(zeroArea, listOf(zeroArea, target)))
        assertFalse(LayoutTransform.isHeavilyOverlapped(target, listOf(target, zeroArea)))
    }

    @Test
    fun bindingsCoverStickTriggerChordToggleMotionRecenterMacroReservedAndDefaults() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val doc = LayoutDocument(
            id = "custom_test",
            name = "Custom",
            widgets = listOf(
                LayoutWidget(
                    id = "r_stick",
                    type = WidgetType.STICK,
                    x = 0.05f,
                    y = 0.50f,
                    w = 0.20f,
                    h = 0.40f,
                    label = "R",
                    stickOptions = StickOptions(target = StickTarget.RIGHT),
                ),
                LayoutWidget(
                    id = "trig",
                    type = WidgetType.TRIGGER,
                    x = 0.05f,
                    y = 0.05f,
                    w = 0.15f,
                    h = 0.12f,
                    label = "RT",
                    action = LayoutAction.Trigger(TriggerTarget.RIGHT),
                ),
                LayoutWidget(
                    id = "chord",
                    type = WidgetType.BUTTON,
                    x = 0.30f,
                    y = 0.10f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "AB",
                    iconId = "unknown_icon",
                    colorToken = "unknown_token",
                    action = LayoutAction.GamepadButton(GamepadButtonId.A, chord = listOf(GamepadButtonId.B)),
                ),
                LayoutWidget(
                    id = "toggle_x",
                    type = WidgetType.BUTTON,
                    x = 0.45f,
                    y = 0.10f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "X",
                    buttonOptions = ButtonOptions(mode = ButtonInputMode.TOGGLE),
                    action = LayoutAction.GamepadButton(GamepadButtonId.X),
                ),
                LayoutWidget(
                    id = "macro_btn",
                    type = WidgetType.BUTTON,
                    x = 0.60f,
                    y = 0.10f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "M",
                    action = LayoutAction.Macro("m1"),
                ),
                LayoutWidget(
                    id = "reserved_btn",
                    type = WidgetType.BUTTON,
                    x = 0.75f,
                    y = 0.10f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "K",
                    action = LayoutAction.Key("SPACE"),
                ),
                LayoutWidget(
                    id = "gyro",
                    type = WidgetType.BUTTON,
                    x = 0.30f,
                    y = 0.30f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "GYRO",
                    action = LayoutAction.MotionSwitch,
                    visibleWhen = WidgetVisibilitySpec(gyroModes = listOf(GyroMode.TOGGLE, GyroMode.HOLD)),
                ),
                LayoutWidget(
                    id = "recenter",
                    type = WidgetType.BUTTON,
                    x = 0.45f,
                    y = 0.30f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "REC",
                    action = LayoutAction.Recenter,
                    visibleWhen = WidgetVisibilitySpec(motionOutput = MotionOutput.STICK, motionActive = true),
                ),
            ),
        )

        val built = ControllerWidgetLayout.fromDocument(doc, bounds)
        val stick = built.widgets.filterIsInstance<StickWidget>().single()
        assertEquals(StickTarget.RIGHT, stick.target)

        val trigger = built.widgets.filterIsInstance<TriggerWidget>().single()
        assertEquals(TriggerTarget.RIGHT, trigger.spec.target)
        assertFalse(trigger.spec.sticky)
        assertEquals(1.0f, trigger.spec.hairTriggerThreshold, 0f)

        val stickDefaults = built.widgets.filterIsInstance<StickWidget>().single()
        assertEquals(io.github.adyan5786.phantompad.core.input.StickDeadzoneShape.RADIAL, stickDefaults.spec.deadzoneShape)
        assertEquals(0.0f, stickDefaults.spec.outerDeadzone, 0f)

        val chordVisual = built.visuals.first { it.label == "AB" }
        assertEquals(WidgetColorRole.NEUTRAL, chordVisual.colorRole)
        assertEquals(WidgetVisualKind.BUTTON_RECT, chordVisual.kind)
        assertEquals(PadButtons.A or PadButtons.B, chordVisual.buttonMask)

        val macroVisual = built.visuals.first { it.label == "M" }
        assertEquals(PadButtons.NONE, macroVisual.buttonMask)

        val reservedVisual = built.visuals.first { it.label == "K" }
        assertEquals(PadButtons.NONE, reservedVisual.buttonMask)
        val keyWidget = built.widgets.filterIsInstance<ButtonWidget>().first { it.id == reservedVisual.widgetId }
        assertEquals(PcKeyCode.SPACE.code, keyWidget.pcKeyCode)

        val mediaBuilt = ControllerWidgetLayout.fromDocument(LayoutPresets.MEDIA_MOUSE, bounds)
        val tp = mediaBuilt.widgets.filterIsInstance<TouchpadWidget>().single()
        assertTrue(tp.tapToClick && tp.twoFingerScroll && !tp.invertScroll)

        assertTrue(built.visuals.first { it.label == "GYRO" }.isGyroControl)
        assertTrue(built.visuals.first { it.label == "REC" }.isRecenterControl)

        // Toggle button persists state after pointer up
        val toggleVisual = built.visuals.first { it.label == "X" }
        val toggleRect = toggleVisual.shape as RectZone
        val proc = MultiTouchProcessor(built.widgets)
        proc.onPointerDown(1L, toggleRect.left + 5f, toggleRect.top + 5f)
        assertEquals(PadButtons.X, proc.buttons)
        proc.onPointerUp(1L)
        assertEquals(PadButtons.X, proc.buttons)
        proc.onPointerDown(2L, toggleRect.left + 5f, toggleRect.top + 5f)
        proc.onPointerUp(2L)
        assertEquals(0, proc.buttons)

        // visibleWhen evaluated against effective motion config
        val off = built.filterVisible(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = false))
        assertFalse(off.visuals.any { it.isGyroControl })
        assertFalse(off.visuals.any { it.isRecenterControl })

        val dsuToggle = built.filterVisible(MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.TOGGLE))
        assertTrue(dsuToggle.visuals.any { it.isGyroControl })
        assertFalse(dsuToggle.visuals.any { it.isRecenterControl })
    }

    @Test
    fun builtinLayoutsRoundTripThroughFromDocumentAndHaveValidIds() {
        val bounds = RectZone(0f, 0f, 2400f, 1080f)
        for (doc in BuiltinLayouts.ALL) {
            val validation = LayoutValidator.validate(doc)
            assertTrue("${doc.id} validation errors: ${validation.errors}", validation.isValid)
            val built = ControllerWidgetLayout.fromDocument(doc, bounds)
            assertTrue(built.widgets.isNotEmpty())
            assertEquals(built.widgets.size, built.visuals.size)
            for (v in built.visuals) {
                if (v.kind == WidgetVisualKind.BUTTON_ROUND || v.kind == WidgetVisualKind.STICK || v.kind == WidgetVisualKind.DPAD_CROSS) {
                    assertTrue(v.shape is CircleZone)
                }
            }
        }
    }

    @Test
    fun controlScaleScalesAroundCenterClampsBoundsAndPreservesHitboxParity() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val btn = LayoutWidget(
            id = "center_btn",
            type = WidgetType.BUTTON,
            x = 0.40f,
            y = 0.40f,
            w = 0.20f,
            h = 0.20f,
            label = "A",
            action = LayoutAction.GamepadButton(GamepadButtonId.A),
        )
        val scaledUpDoc = LayoutDocument(id = "scale_up", name = "Scale Up", controlScale = 1.25f, widgets = listOf(btn))
        val builtUp = LayoutTransform.buildFromDocument(scaledUpDoc, bounds)
        val rectUp = builtUp.visuals.single().shape as RectZone
        // Center stays at (1000, 500), size scales from (400, 200) to (500, 250)
        assertEquals(1000f, (rectUp.left + rectUp.right) * 0.5f, 0.5f)
        assertEquals(500f, (rectUp.top + rectUp.bottom) * 0.5f, 0.5f)
        assertEquals(500f, rectUp.width, 0.5f)
        assertEquals(250f, rectUp.height, 0.5f)
        // Visual shape and widget hitShape match identically (D-051 parity)
        assertEquals(rectUp, builtUp.widgets.single().hitShape)

        // Small widget scaled down respects MIN_WIDGET_SIZE (0.02)
        val tiny = LayoutTransform.scaleNormalizedRect(0.5f, 0.5f, 0.02f, 0.02f, 0.75f)
        assertEquals(LayoutValidator.MIN_WIDGET_SIZE, tiny.w, 1e-5f)
        assertEquals(LayoutValidator.MIN_WIDGET_SIZE, tiny.h, 1e-5f)

        // Edge widget scaled up clamps strictly inside [0, 1]
        val edge = LayoutTransform.scaleNormalizedRect(0.0f, 0.0f, 0.20f, 0.20f, 1.25f)
        assertTrue(edge.x >= 0f && edge.y >= 0f)
        assertTrue(edge.x + edge.w <= 1f && edge.y + edge.h <= 1f)
    }

    @Test
    fun mirrorDocumentFlipsGeometryTriggerAxisStickZoneAndMenuPositionPreservingActions() {
        val doc = LayoutDocument(
            id = "mirror_test",
            name = "Mirror Test",
            orientation = LayoutOrientation.AUTO,
            menuPosition = NormalizedPoint(0.20f, 0.90f),
            widgets = listOf(
                LayoutWidget(
                    id = "trig_left",
                    type = WidgetType.TRIGGER,
                    x = 0.05f,
                    y = 0.10f,
                    w = 0.20f,
                    h = 0.15f,
                    label = "LT",
                    action = LayoutAction.Trigger(TriggerTarget.LEFT),
                    triggerOptions = TriggerOptions(mode = TriggerMode.SLIDER, axis = SliderAxis.HORIZONTAL_RIGHT),
                ),
                LayoutWidget(
                    id = "trig_vert",
                    type = WidgetType.TRIGGER,
                    x = 0.10f,
                    y = 0.30f,
                    w = 0.10f,
                    h = 0.20f,
                    label = "RT",
                    action = LayoutAction.Trigger(TriggerTarget.RIGHT),
                    triggerOptions = TriggerOptions(mode = TriggerMode.SLIDER, axis = SliderAxis.VERTICAL_DOWN),
                ),
                LayoutWidget(
                    id = "ls",
                    type = WidgetType.STICK,
                    x = 0.10f,
                    y = 0.55f,
                    w = 0.20f,
                    h = 0.30f,
                    stickOptions = StickOptions(
                        target = StickTarget.LEFT,
                        touchZone = NormalizedRect(0.0f, 0.50f, 0.40f, 0.50f),
                    ),
                ),
            ),
            landscapeVariant = LayoutVariant(
                widgets = listOf(
                    LayoutWidget(
                        id = "lv_trig",
                        type = WidgetType.TRIGGER,
                        x = 0.70f,
                        y = 0.10f,
                        w = 0.20f,
                        h = 0.15f,
                        action = LayoutAction.Trigger(TriggerTarget.RIGHT),
                        triggerOptions = TriggerOptions(mode = TriggerMode.SLIDER, axis = SliderAxis.HORIZONTAL_LEFT),
                    ),
                ),
                menuPosition = NormalizedPoint(0.30f, 0.08f),
            ),
        )

        val mirrored = LayoutTransform.mirrorDocument(doc)
        assertEquals(0.80f, mirrored.menuPosition!!.x, 1e-5f)
        assertEquals(0.90f, mirrored.menuPosition!!.y, 1e-5f)

        val mTrigLeft = mirrored.widgets[0]
        assertEquals(0.75f, mTrigLeft.x, 1e-5f)
        assertEquals(SliderAxis.HORIZONTAL_LEFT, mTrigLeft.triggerOptions!!.axis)
        assertEquals(LayoutAction.Trigger(TriggerTarget.LEFT), mTrigLeft.action)

        val mTrigVert = mirrored.widgets[1]
        assertEquals(0.80f, mTrigVert.x, 1e-5f)
        assertEquals(SliderAxis.VERTICAL_DOWN, mTrigVert.triggerOptions!!.axis)

        val mStick = mirrored.widgets[2]
        assertEquals(0.70f, mStick.x, 1e-5f)
        assertEquals(0.60f, mStick.stickOptions!!.touchZone!!.x, 1e-5f)
        assertEquals(StickTarget.LEFT, mStick.stickOptions!!.target)

        val mLv = mirrored.landscapeVariant!!
        assertEquals(0.70f, mLv.menuPosition!!.x, 1e-5f)
        assertEquals(0.10f, mLv.widgets[0].x, 1e-5f)
        assertEquals(SliderAxis.HORIZONTAL_RIGHT, mLv.widgets[0].triggerOptions!!.axis)

        // Double mirror restores original geometry & axes
        val restored = LayoutTransform.mirrorDocument(mirrored)
        assertEquals(doc.menuPosition!!.x, restored.menuPosition!!.x, 1e-5f)
        assertEquals(doc.widgets[0].x, restored.widgets[0].x, 1e-5f)
        assertEquals(doc.widgets[0].triggerOptions!!.axis, restored.widgets[0].triggerOptions!!.axis)
    }
}
