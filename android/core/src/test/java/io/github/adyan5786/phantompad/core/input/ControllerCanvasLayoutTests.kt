package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.GyroStickMapper
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerCanvasLayoutTests {

    @Test
    fun computeSafeBoundsTakesPerSideMaxAndClampsSafely() {
        val bounds = CanvasInsets.computeSafeBounds(
            canvasWidth = 2400f,
            canvasHeight = 1080f,
            cutout = SafeInsets(left = 80f, top = 0f, right = 12f, bottom = 0f),
            systemGestures = SafeInsets(left = 40f, top = 24f, right = 48f, bottom = 36f),
            minPaddingPx = 20f,
        )
        assertEquals(80f, bounds.left, 0.001f)
        assertEquals(24f, bounds.top, 0.001f)
        assertEquals(2400f - 48f, bounds.right, 0.001f)
        assertEquals(1080f - 36f, bounds.bottom, 0.001f)

        val empty = CanvasInsets.computeSafeBounds(0f, 1080f)
        assertEquals(0f, empty.width, 0.001f)

        val clamped = CanvasInsets.computeSafeBounds(
            canvasWidth = 100f,
            canvasHeight = 100f,
            cutout = SafeInsets(left = 80f, top = 70f, right = 80f, bottom = 70f),
        )
        assertTrue(clamped.left <= clamped.right)
        assertTrue(clamped.top <= clamped.bottom)
    }

    @Test
    fun edgeGuardFiltersAccidentalEdgeAndCutoutTouches() {
        val guard = CanvasInsets.computeEdgeGuard(
            cutout = SafeInsets(left = 64f, top = 0f, right = 0f, bottom = 0f),
            minEdgePx = 24f,
        )
        assertEquals(64f, guard.left, 0.001f)
        assertEquals(24f, guard.top, 0.001f)
        assertEquals(24f, guard.right, 0.001f)
        assertEquals(24f, guard.bottom, 0.001f)

        assertTrue(CanvasInsets.isAccidentalEdgeTouch(30f, 500f, 2400f, 1080f, guard))
        assertTrue(CanvasInsets.isAccidentalEdgeTouch(1200f, 10f, 2400f, 1080f, guard))
        assertTrue(CanvasInsets.isAccidentalEdgeTouch(2390f, 500f, 2400f, 1080f, guard))
        assertTrue(CanvasInsets.isAccidentalEdgeTouch(1200f, 1070f, 2400f, 1080f, guard))
        assertTrue(CanvasInsets.isAccidentalEdgeTouch(Float.NaN, 500f, 2400f, 1080f, guard))
        assertFalse(CanvasInsets.isAccidentalEdgeTouch(120f, 500f, 2400f, 1080f, guard))
    }

    @Test
    fun xboxAndWideLayoutsStayInsideSafeBoundsAndHonorPaddingAndStickZones() {
        val safe = CanvasInsets.computeSafeBounds(
            canvasWidth = 2400f,
            canvasHeight = 1080f,
            cutout = SafeInsets(left = 84f),
            systemGestures = SafeInsets(bottom = 48f, right = 32f),
            minPaddingPx = 16f,
        )
        val hitPad = 18f

        for (layoutId in listOf(LayoutId.XBOX, LayoutId.WIDE)) {
            val built = ControllerWidgetLayout.build(layoutId, safe, hitPadPx = hitPad)
            assertEquals(built.widgets.size, built.visuals.size)
            assertTrue(built.widgets.isNotEmpty())

            for (i in built.visuals.indices) {
                val visual = built.visuals[i]
                val widget = built.widgets[i]
                when (val s = visual.shape) {
                    is RectZone -> {
                        assertTrue("$layoutId rect left inside safeBounds", s.left >= safe.left - 0.01f)
                        assertTrue("$layoutId rect top inside safeBounds", s.top >= safe.top - 0.01f)
                        assertTrue("$layoutId rect right inside safeBounds", s.right <= safe.right + 0.01f)
                        assertTrue("$layoutId rect bottom inside safeBounds", s.bottom <= safe.bottom + 0.01f)
                        val hit = widget.hitShape as RectZone
                        assertEquals(s.left - hitPad, hit.left, 0.01f)
                        assertEquals(s.right + hitPad, hit.right, 0.01f)
                    }
                    is CircleZone -> {
                        assertTrue("$layoutId circle left inside safeBounds", s.cx - s.radius >= safe.left - 0.01f)
                        assertTrue("$layoutId circle top inside safeBounds", s.cy - s.radius >= safe.top - 0.01f)
                        assertTrue("$layoutId circle right inside safeBounds", s.cx + s.radius <= safe.right + 0.01f)
                        assertTrue("$layoutId circle bottom inside safeBounds", s.cy + s.radius <= safe.bottom + 0.01f)
                        if (widget is StickWidget) {
                            assertEquals(StickOriginMode.FIXED, widget.spec.originMode)
                            val hit = widget.hitShape as RectZone
                            val expected = StickSpec.fixedHitZone(
                                widget.spec.baseCx,
                                widget.spec.baseCy,
                                widget.spec.baseRadius,
                                safe,
                            )
                            assertEquals(expected.left, hit.left, 0.01f)
                            assertEquals(expected.top, hit.top, 0.01f)
                            assertEquals(expected.right, hit.right, 0.01f)
                            assertEquals(expected.bottom, hit.bottom, 0.01f)
                            assertTrue(hit.width <= widget.spec.baseRadius * 2f * StickSpec.FIXED_STICK_HIT_SCALE + 0.01f)
                            assertTrue(hit.height <= widget.spec.baseRadius * 2f * StickSpec.FIXED_STICK_HIT_SCALE + 0.01f)
                        } else {
                            val hit = widget.hitShape as CircleZone
                            assertEquals(s.radius + hitPad, hit.radius, 0.01f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun paddedHitAreaCatchesEdgeTapAndVisualStateVersionGatesRedraws() {
        val safe = RectZone(0f, 0f, 2000f, 1000f)
        val built = ControllerWidgetLayout.build(LayoutId.XBOX, safe, hitPadPx = 20f)
        val processor = MultiTouchProcessor(built.widgets)

        // Find A button visual and tap 10px outside its visual right edge (inside 20px hit pad).
        val aIdx = built.visuals.indexOfFirst { it.label == "A" }
        assertTrue(aIdx >= 0)
        val aCircle = built.visuals[aIdx].shape as CircleZone
        val tapX = aCircle.cx + aCircle.radius + 10f
        val tapY = aCircle.cy
        assertFalse(aCircle.contains(tapX, tapY))

        val v0 = processor.visualStateVersion
        assertTrue(processor.onPointerDown(1L, tapX, tapY))
        assertTrue((processor.buttons and PadButtons.A) != 0)
        val v1 = processor.visualStateVersion
        assertTrue(v1 > v0)

        // Move on button does not change visual state or version.
        assertFalse(processor.onPointerMove(1L, tapX + 1f, tapY))
        assertEquals(v1, processor.visualStateVersion)

        // Background miss does not increment visualStateVersion.
        assertFalse(processor.onPointerDown(2L, 1000f, 700f))
        assertEquals(v1, processor.visualStateVersion)
        assertFalse(processor.onPointerUp(2L))
        assertEquals(v1, processor.visualStateVersion)

        // Releasing A updates visualStateVersion.
        assertTrue(processor.onPointerUp(1L))
        assertEquals(0, processor.buttons)
        assertTrue(processor.visualStateVersion > v1)

        // Off-center tap inside stick touchZone immediately deflects stick (FIXED origin mode).
        val leftStick = built.widgets.filterIsInstance<StickWidget>().first { it.target == StickTarget.LEFT }
        val offCenterX = leftStick.spec.baseCx + leftStick.spec.baseRadius * 0.6f
        assertTrue(processor.onPointerDown(3L, offCenterX, leftStick.spec.baseCy))
        assertTrue(processor.leftX > 0)
        assertTrue(processor.onPointerUp(3L))
    }

    @Test
    fun multiTouchProcessorHotPathIsZeroAllocationWithBuiltLayout() {
        val safe = RectZone(40f, 20f, 2360f, 1040f)
        val built = ControllerWidgetLayout.build(LayoutId.WIDE, safe, hitPadPx = 12f)
        val processor = MultiTouchProcessor(built.widgets)
        val stickIdx = built.visuals.indexOfFirst { it.kind == WidgetVisualKind.STICK }
        val stickCircle = built.visuals[stickIdx].shape as CircleZone

        val bytes = AllocationProbe.minAllocatedBytes {
            processor.onPointerDown(1L, stickCircle.cx, stickCircle.cy)
            processor.onPointerMove(1L, stickCircle.cx + 25f, stickCircle.cy - 15f)
            processor.onPointerUp(1L)
        }
        assertEquals("Expected 0 bytes allocated on steady-state touch path", 0L, bytes)
    }

    @Test
    fun wideSwitchLabelsAndCenterButtonsPreserveXboxWireMappings() {
        val safe = RectZone(0f, 0f, 2000f, 1000f)

        val xbox = ControllerWidgetLayout.build(LayoutId.XBOX, safe)
        val xboxBack = xbox.visuals.first { it.label == "BACK" }
        val xboxStart = xbox.visuals.first { it.label == "START" }
        assertEquals(PadButtons.BACK, xboxBack.buttonMask)
        assertEquals(PadButtons.START, xboxStart.buttonMask)
        assertTrue((xboxBack.shape as RectZone).right < (xboxStart.shape as RectZone).left)

        val wide = ControllerWidgetLayout.build(LayoutId.WIDE, safe)
        val wideMinus = wide.visuals.first { it.label == "-" }
        val widePlus = wide.visuals.first { it.label == "+" }
        assertEquals(PadButtons.BACK, wideMinus.buttonMask)
        assertEquals(PadButtons.START, widePlus.buttonMask)
        assertTrue((wideMinus.shape as RectZone).right < (widePlus.shape as RectZone).left)

        val faceButtons = wide.visuals.filter { it.kind == WidgetVisualKind.BUTTON_ROUND }
        assertEquals(4, faceButtons.size)
        for (face in faceButtons) {
            assertEquals(WidgetColorRole.NEUTRAL, face.colorRole)
        }
        val topFace = faceButtons.minBy { (it.shape as CircleZone).cy }
        val bottomFace = faceButtons.maxBy { (it.shape as CircleZone).cy }
        val leftFace = faceButtons.minBy { (it.shape as CircleZone).cx }
        val rightFace = faceButtons.maxBy { (it.shape as CircleZone).cx }
        assertEquals("X", topFace.label)
        assertEquals(PadButtons.Y, topFace.buttonMask)
        assertEquals("Y", leftFace.label)
        assertEquals(PadButtons.X, leftFace.buttonMask)
        assertEquals("A", rightFace.label)
        assertEquals(PadButtons.B, rightFace.buttonMask)
        assertEquals("B", bottomFace.label)
        assertEquals(PadButtons.A, bottomFace.buttonMask)

        val zl = wide.visuals.first { it.label == "ZL" }
        val zr = wide.visuals.first { it.label == "ZR" }
        assertEquals(TriggerTarget.LEFT, zl.triggerTarget)
        assertEquals(TriggerTarget.RIGHT, zr.triggerTarget)
        assertTrue((zl.shape as RectZone).right < (zr.shape as RectZone).left)

        val l = wide.visuals.first { it.label == "L" }
        val r = wide.visuals.first { it.label == "R" }
        assertEquals(PadButtons.LB, l.buttonMask)
        assertEquals(PadButtons.RB, r.buttonMask)
        assertTrue((l.shape as RectZone).right < (r.shape as RectZone).left)
    }

    @Test
    fun visibleWhenFiltersGyroAndRecenterAndLayoutsDoNotOverlap() {
        val safe = RectZone(30f, 20f, 2370f, 1060f)

        for (layoutId in listOf(LayoutId.XBOX, LayoutId.WIDE)) {
            val full = ControllerWidgetLayout.build(layoutId, safe, hitPadPx = 8f)
            assertTrue("$layoutId should have GYRO visual", full.visuals.any { it.isGyroControl })
            assertTrue("$layoutId should have RECENTER visual", full.visuals.any { it.isRecenterControl })
            assertEquals("RECENTER", full.visuals.first { it.isRecenterControl }.label)

            // Check GYRO and RECENTER do not overlap any other widget.
            for (i in full.visuals.indices) {
                val vi = full.visuals[i]
                if (!vi.isGyroControl && !vi.isRecenterControl) continue
                val a = vi.shape as RectZone
                for (j in full.visuals.indices) {
                    if (i == j) continue
                    val vj = full.visuals[j]
                    val (bl, bt, br, bb) = when (val b = vj.shape) {
                        is RectZone -> listOf(b.left, b.top, b.right, b.bottom)
                        is CircleZone -> listOf(b.cx - b.radius, b.cy - b.radius, b.cx + b.radius, b.cy + b.radius)
                    }
                    val overlap = a.left < br && a.right > bl && a.top < bb && a.bottom > bt
                    assertFalse("$layoutId ${vi.label} overlaps ${vj.label}", overlap)
                }
            }

            // Off + no tilt: neither GYRO nor RECENTER visible
            val offLayout = full.filterVisible(MotionConfig(gyroMode = GyroMode.OFF, tiltEnabled = false))
            assertFalse(offLayout.visuals.any { it.isGyroControl })
            assertFalse(offLayout.visuals.any { it.isRecenterControl })

            // DSU + gyro OFF + tilt enabled: motionActive is false (matches MotionConfig.needsMotion())
            val dsuTiltOnly = MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.OFF, tiltEnabled = true)
            assertFalse(WidgetVisibilityCondition(motionActive = true).matches(dsuTiltOnly))
            assertTrue(WidgetVisibilityCondition(motionActive = false).matches(dsuTiltOnly))

            // Stick + Always: RECENTER visible, GYRO hidden
            val alwaysStick = full.filterVisible(MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.ALWAYS))
            assertFalse(alwaysStick.visuals.any { it.isGyroControl })
            assertTrue(alwaysStick.visuals.any { it.isRecenterControl })

            // Stick + Toggle: both GYRO and RECENTER visible; label is GYRO OFF / GYRO ON
            val toggleStickCfg = MotionConfig(motionOutput = MotionOutput.STICK, gyroMode = GyroMode.TOGGLE)
            val toggleStick = full.filterVisible(toggleStickCfg)
            assertTrue(toggleStick.visuals.any { it.isGyroControl })
            assertTrue(toggleStick.visuals.any { it.isRecenterControl })
            val stickMapper = GyroStickMapper(toggleStickCfg)
            val stickProc = MultiTouchProcessor(toggleStick.widgets, stickMapper)
            val stickGyroVisual = toggleStick.visuals.first { it.isGyroControl }
            assertEquals("GYRO OFF", stickProc.widgetDisplayLabel(stickGyroVisual))
            stickMapper.setToggledOn(true)
            assertEquals("GYRO ON", stickProc.widgetDisplayLabel(stickGyroVisual))

            // DSU + Hold: GYRO visible, RECENTER hidden; label is MOTION OFF / MOTION ON
            val holdDsuCfg = MotionConfig(motionOutput = MotionOutput.DSU, gyroMode = GyroMode.HOLD, tiltEnabled = true)
            val holdDsu = full.filterVisible(holdDsuCfg)
            assertTrue(holdDsu.visuals.any { it.isGyroControl })
            assertFalse(holdDsu.visuals.any { it.isRecenterControl })
            val dsuMapper = GyroStickMapper(holdDsuCfg)
            val dsuProc = MultiTouchProcessor(holdDsu.widgets, dsuMapper)
            val dsuGyroVisual = holdDsu.visuals.first { it.isGyroControl }
            assertEquals("MOTION OFF", dsuProc.widgetDisplayLabel(dsuGyroVisual))
            dsuMapper.setHoldPressed(true)
            assertEquals("MOTION ON", dsuProc.widgetDisplayLabel(dsuGyroVisual))
        }
    }

    @Test
    fun noGyroWidgetFallbackTreatsToggleAndHoldAsAlways() {
        val safe = RectZone(0f, 0f, 2000f, 1000f)
        val noGyroWidgets = ControllerWidgetLayout.build(LayoutId.XBOX, safe)
            .widgets
            .filter { !(it is ButtonWidget && it.isGyroControl) }
            .toTypedArray()

        val toggleMapper = GyroStickMapper(MotionConfig(gyroMode = GyroMode.TOGGLE))
        MultiTouchProcessor(noGyroWidgets, toggleMapper)
        assertTrue(toggleMapper.isGyroEnabled)

        val holdMapper = GyroStickMapper(MotionConfig(gyroMode = GyroMode.HOLD))
        MultiTouchProcessor(noGyroWidgets, holdMapper)
        assertTrue(holdMapper.isGyroEnabled)
    }

    @Test
    fun fixedStickCompactSquareHitboxCatchesCornersAndPreventsMisTaps() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val presets = listOf(
            io.github.adyan5786.phantompad.core.layout.LayoutPresets.SWITCH,
            io.github.adyan5786.phantompad.core.layout.LayoutPresets.XBOX,
            io.github.adyan5786.phantompad.core.layout.LayoutPresets.DUALSENSE,
            io.github.adyan5786.phantompad.core.layout.LayoutPresets.GAMECUBE,
            io.github.adyan5786.phantompad.core.layout.LayoutPresets.FPS,
            io.github.adyan5786.phantompad.core.layout.LayoutPresets.MINIMAL,
        )

        for (doc in presets) {
            val built = ControllerWidgetLayout.fromDocument(doc, bounds, hitPadPx = 18f)
            val proc = MultiTouchProcessor(built.widgets)
            val rightStickIdx = built.widgets.indexOfFirst { it is StickWidget && it.target == StickTarget.RIGHT }
            val rightStick = if (rightStickIdx >= 0) built.widgets[rightStickIdx] as StickWidget else null

            // Empty center between face buttons must never activate the right stick.
            val faceLabels = when (doc.id) {
                "dualsense" -> setOf("triangle", "square", "circle", "cross")
                else -> setOf("a", "b", "x", "y")
            }
            val faceCircles = doc.widgets.indices
                .filter { doc.widgets[it].id in faceLabels }
                .mapNotNull { built.visuals.getOrNull(it)?.shape as? CircleZone }
            if (faceCircles.size >= 3 && rightStick != null) {
                val centerX = faceCircles.map { it.cx }.average().toFloat()
                val centerY = faceCircles.map { it.cy }.average().toFloat()
                proc.onPointerDown(10L, centerX, centerY)
                assertTrue(
                    "${doc.id}: empty face-button center activated right stick",
                    proc.ownerWidgetId(10L) != rightStick.id,
                )
                proc.onPointerUp(10L)
            }

            // Tapping D-pad edge or SPRINT/HOME/START/LS/RS/Exit must never activate a stick.
            val stickIds = built.widgets.filterIsInstance<StickWidget>().map { it.id }.toSet()
            for (i in built.visuals.indices) {
                val w = built.widgets[i]
                val v = built.visuals[i]
                val isTargetButton = v.label in setOf("SPRINT", "HOME", "START", "LS", "RS", "MELEE")
                if (w is DpadWidget) {
                    val c = v.shape as CircleZone
                    proc.onPointerDown(20L, c.cx + c.radius * 0.85f, c.cy)
                    assertFalse(
                        "${doc.id}: D-pad edge activated a stick",
                        proc.ownerWidgetId(20L) in stickIds,
                    )
                    proc.onPointerUp(20L)
                } else if (isTargetButton) {
                    val (tx, ty) = when (val s = v.shape) {
                        is RectZone -> ((s.left + s.right) * 0.5f) to ((s.top + s.bottom) * 0.5f)
                        is CircleZone -> s.cx to s.cy
                    }
                    proc.onPointerDown(21L, tx, ty)
                    assertFalse(
                        "${doc.id}: '${v.label}' activated a stick",
                        proc.ownerWidgetId(21L) in stickIds,
                    )
                    proc.onPointerUp(21L)
                }
            }

            // Verify compact centered square hitbox, side margin, and square corner catches.
            for (stick in built.widgets.filterIsInstance<StickWidget>()) {
                val hit = stick.hitShape as RectZone
                val expected = StickSpec.fixedHitZone(
                    stick.spec.baseCx,
                    stick.spec.baseCy,
                    stick.spec.baseRadius,
                    bounds,
                )
                assertEquals(expected.left, hit.left, 0.01f)
                assertEquals(expected.top, hit.top, 0.01f)
                assertEquals(expected.right, hit.right, 0.01f)
                assertEquals(expected.bottom, hit.bottom, 0.01f)

                // Point just outside visible ring (at 1.20 * r) inside the 1.40 * r square margin.
                val marginX = (stick.spec.baseCx + stick.spec.baseRadius * 1.20f)
                    .coerceIn(hit.left + 1f, hit.right - 1f)
                val marginY = stick.spec.baseCy
                val nonStickAtMargin = built.widgets.any { it !is StickWidget && it.hitShape.contains(marginX, marginY) }
                if (!nonStickAtMargin) {
                    assertTrue(proc.onPointerDown(30L, marginX, marginY))
                    assertEquals(stick.id, proc.ownerWidgetId(30L))
                    proc.onPointerUp(30L)
                }

                // Square corner just inside the 1.40 * r box (outside the inscribed circle of radius 1.40 * r).
                val cornerX = stick.spec.baseCx + (hit.right - stick.spec.baseCx) * 0.92f
                val cornerY = stick.spec.baseCy + (hit.bottom - stick.spec.baseCy) * 0.92f
                val nonStickAtCorner = built.widgets.any { it !is StickWidget && it.hitShape.contains(cornerX, cornerY) }
                if (!nonStickAtCorner && hit.contains(cornerX, cornerY)) {
                    assertTrue(proc.onPointerDown(31L, cornerX, cornerY))
                    assertEquals(stick.id, proc.ownerWidgetId(31L))
                    proc.onPointerUp(31L)
                }

                // Tapping far from the stick (opposite half of screen) must not activate this stick.
                val farX = if (stick.spec.baseCx < bounds.width * 0.5f) bounds.width * 0.85f else bounds.width * 0.15f
                val farY = bounds.height * 0.5f
                proc.onPointerDown(32L, farX, farY)
                assertTrue(
                    "${doc.id}: far tap activated stick ${stick.target}",
                    proc.ownerWidgetId(32L) != stick.id,
                )
                proc.onPointerUp(32L)
            }
        }
    }

    @Test
    fun fixedStickHonorsExplicitTouchZoneWhenConfigured() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val doc = io.github.adyan5786.phantompad.core.layout.LayoutDocument(
            id = "fixed_explicit_zone_test",
            name = "FixedExplicit",
            widgets = listOf(
                io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                    id = "fx",
                    type = io.github.adyan5786.phantompad.core.layout.WidgetType.STICK,
                    x = 0.10f,
                    y = 0.40f,
                    w = 0.16f,
                    h = 0.32f,
                    label = "L",
                    stickOptions = io.github.adyan5786.phantompad.core.layout.StickOptions(
                        target = StickTarget.LEFT,
                        originMode = StickOriginMode.FIXED,
                        touchZone = io.github.adyan5786.phantompad.core.layout.NormalizedRect(0.02f, 0.20f, 0.45f, 0.78f),
                    ),
                ),
            ),
        )
        val built = ControllerWidgetLayout.fromDocument(doc, bounds)
        val stick = built.widgets.filterIsInstance<StickWidget>().single()
        val hit = stick.hitShape as RectZone
        assertEquals(0.02f * bounds.width, hit.left, 0.01f)
        assertEquals(0.20f * bounds.height, hit.top, 0.01f)
        assertEquals(0.47f * bounds.width, hit.right, 0.01f)
        assertEquals(0.98f * bounds.height, hit.bottom, 0.01f)
    }

    @Test
    fun floatingStickHonorsExplicitTouchZoneAndNonStickTakesPriority() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val doc = io.github.adyan5786.phantompad.core.layout.LayoutDocument(
            id = "floating_test",
            name = "Floating",
            widgets = listOf(
                io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                    id = "fs",
                    type = io.github.adyan5786.phantompad.core.layout.WidgetType.STICK,
                    x = 0.10f,
                    y = 0.40f,
                    w = 0.16f,
                    h = 0.32f,
                    label = "L",
                    stickOptions = io.github.adyan5786.phantompad.core.layout.StickOptions(
                        target = StickTarget.LEFT,
                        originMode = StickOriginMode.FLOATING,
                        touchZone = io.github.adyan5786.phantompad.core.layout.NormalizedRect(0.02f, 0.20f, 0.45f, 0.78f),
                    ),
                ),
                io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                    id = "btn_inside",
                    type = io.github.adyan5786.phantompad.core.layout.WidgetType.BUTTON,
                    x = 0.30f,
                    y = 0.30f,
                    w = 0.10f,
                    h = 0.10f,
                    label = "A",
                    action = io.github.adyan5786.phantompad.core.layout.LayoutAction.GamepadButton(
                        io.github.adyan5786.phantompad.core.layout.GamepadButtonId.A,
                    ),
                ),
            ),
        )
        val built = ControllerWidgetLayout.fromDocument(doc, bounds)
        val stick = built.widgets.filterIsInstance<StickWidget>().single()
        val btn = built.widgets.filterIsInstance<ButtonWidget>().single()
        assertTrue(stick.hitShape is RectZone)

        val proc = MultiTouchProcessor(built.widgets)
        // Inside explicit floating touchZone but outside visual base circle -> activates stick
        proc.onPointerDown(1L, 0.06f * bounds.width, 0.25f * bounds.height)
        assertEquals(stick.id, proc.ownerWidgetId(1L))
        proc.onPointerUp(1L)

        // Button inside floating touchZone takes strict priority over stick
        val br = btn.hitShape as RectZone
        proc.onPointerDown(2L, (br.left + br.right) * 0.5f, (br.top + br.bottom) * 0.5f)
        assertEquals(btn.id, proc.ownerWidgetId(2L))
        assertEquals(PadButtons.A, proc.buttons)
        proc.onPointerUp(2L)
    }

    @Test
    fun triggerAndDpadTakePriorityOverOverlappingStick() {
        val bounds = RectZone(0f, 0f, 2000f, 1000f)
        val stick = StickWidget(
            id = 1,
            target = StickTarget.LEFT,
            spec = StickSpec(baseCx = 300f, baseCy = 500f, baseRadius = 150f, originMode = StickOriginMode.FLOATING),
            hitShape = bounds,
        )
        val trigger = TriggerWidget(
            id = 2,
            spec = TriggerSpec(target = TriggerTarget.LEFT, mode = TriggerMode.BUTTON),
            hitShape = RectZone(100f, 100f, 300f, 220f),
        )
        val dpad = DpadWidget(
            id = 3,
            hitShape = CircleZone(500f, 700f, 100f),
            cx = 500f,
            cy = 700f,
        )
        val proc = MultiTouchProcessor(arrayOf(stick, trigger, dpad))

        assertTrue(proc.onPointerDown(1L, 200f, 160f))
        assertEquals(2, proc.ownerWidgetId(1L))
        assertEquals(255, proc.leftTrigger)
        assertEquals(0.toShort(), proc.leftX)
        assertTrue(proc.onPointerUp(1L))

        assertTrue(proc.onPointerDown(2L, 560f, 700f))
        assertEquals(3, proc.ownerWidgetId(2L))
        assertTrue((proc.buttons and PadButtons.D_RIGHT) != 0)
        assertEquals(0.toShort(), proc.leftX)
        assertTrue(proc.onPointerUp(2L))
    }

    @Test
    fun asymmetricDisplayCutoutClampsWidgetsAndHitShapesOnBothOrientations() {
        val leftCutout = CanvasInsets.computeSafeBounds(
            canvasWidth = 2400f,
            canvasHeight = 1080f,
            cutout = SafeInsets(left = 110f, top = 0f, right = 0f, bottom = 0f),
        )
        val rightCutout = CanvasInsets.computeSafeBounds(
            canvasWidth = 2400f,
            canvasHeight = 1080f,
            cutout = SafeInsets(left = 0f, top = 0f, right = 110f, bottom = 0f),
        )
        val doc = io.github.adyan5786.phantompad.core.layout.LayoutPresets.SWITCH

        for ((label, safe) in listOf("left" to leftCutout, "right" to rightCutout)) {
            val built = ControllerWidgetLayout.fromDocument(doc, safe, hitPadPx = 0f)
            for (i in built.visuals.indices) {
                val visual = built.visuals[i]
                when (val s = visual.shape) {
                    is RectZone -> {
                        assertTrue("$label ${visual.label} left >= safe.left", s.left >= safe.left - 0.01f)
                        assertTrue("$label ${visual.label} right <= safe.right", s.right <= safe.right + 0.01f)
                        assertTrue("$label ${visual.label} top >= safe.top", s.top >= safe.top - 0.01f)
                        assertTrue("$label ${visual.label} bottom <= safe.bottom", s.bottom <= safe.bottom + 0.01f)
                    }
                    is CircleZone -> {
                        assertTrue("$label ${visual.label} left >= safe.left", s.cx - s.radius >= safe.left - 0.01f)
                        assertTrue("$label ${visual.label} right <= safe.right", s.cx + s.radius <= safe.right + 0.01f)
                        assertTrue("$label ${visual.label} top >= safe.top", s.cy - s.radius >= safe.top - 0.01f)
                        assertTrue("$label ${visual.label} bottom <= safe.bottom", s.cy + s.radius <= safe.bottom + 0.01f)
                    }
                }
                when (val h = built.widgets[i].hitShape) {
                    is RectZone -> {
                        assertTrue("$label hit ${visual.label} left >= safe.left", h.left >= safe.left - 0.01f)
                        assertTrue("$label hit ${visual.label} right <= safe.right", h.right <= safe.right + 0.01f)
                        assertTrue("$label hit ${visual.label} top >= safe.top", h.top >= safe.top - 0.01f)
                        assertTrue("$label hit ${visual.label} bottom <= safe.bottom", h.bottom <= safe.bottom + 0.01f)
                    }
                    is CircleZone -> {
                        assertTrue("$label hit ${visual.label} left >= safe.left", h.cx - h.radius >= safe.left - 0.01f)
                        assertTrue("$label hit ${visual.label} right <= safe.right", h.cx + h.radius <= safe.right + 0.01f)
                        assertTrue("$label hit ${visual.label} top >= safe.top", h.cy - h.radius >= safe.top - 0.01f)
                        assertTrue("$label hit ${visual.label} bottom <= safe.bottom", h.cy + h.radius <= safe.bottom + 0.01f)
                    }
                }
            }
        }
    }
}
