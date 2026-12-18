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
                            val expectedZone = StickSpec.defaultTouchZone(
                                widget.spec.baseCx,
                                widget.spec.baseCy,
                                widget.spec.baseRadius,
                            )
                            assertEquals(StickOriginMode.FIXED, widget.spec.originMode)
                            assertEquals(expectedZone, widget.spec.touchZone)
                            assertEquals(expectedZone, widget.hitShape)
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
        assertFalse(processor.onPointerDown(2L, 1000f, 200f))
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
}
