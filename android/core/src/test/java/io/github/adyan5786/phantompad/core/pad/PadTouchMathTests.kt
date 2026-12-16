package io.github.adyan5786.phantompad.core.pad

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PadTouchMathTests {

    @Test
    fun stickDeadzoneEdgesAndSmoothRamp() {
        val maxR = 100f
        val dz = 0.20f

        // Center -> 0, 0
        val center = PadTouchMath.computeStickPacked(0f, 0f, maxR, dz)
        assertEquals(0.toShort(), PadTouchMath.unpackStickX(center))
        assertEquals(0.toShort(), PadTouchMath.unpackStickY(center))

        // Inside deadzone (19% of radius) -> 0, 0
        val inside = PadTouchMath.computeStickPacked(19f, 0f, maxR, dz)
        assertEquals(0.toShort(), PadTouchMath.unpackStickX(inside))
        assertEquals(0.toShort(), PadTouchMath.unpackStickY(inside))

        // Exactly on deadzone boundary (20% of radius) -> 0, 0
        val onEdge = PadTouchMath.computeStickPacked(20f, 0f, maxR, dz)
        assertEquals(0.toShort(), PadTouchMath.unpackStickX(onEdge))
        assertEquals(0.toShort(), PadTouchMath.unpackStickY(onEdge))

        // Diagonal inside deadzone (hypot(14, 14) = 19.79 < 20) -> 0, 0
        val diagInside = PadTouchMath.computeStickPacked(14f, -14f, maxR, dz)
        assertEquals(0.toShort(), PadTouchMath.unpackStickX(diagInside))
        assertEquals(0.toShort(), PadTouchMath.unpackStickY(diagInside))

        // Just outside deadzone (21% of radius): scaled = (0.21 - 0.20) / 0.80 = 0.0125 -> ~410
        val justOutside = PadTouchMath.computeStickPacked(21f, 0f, maxR, dz)
        val justX = PadTouchMath.unpackStickX(justOutside).toInt()
        assertTrue("Expected small positive X just outside deadzone, got $justX", justX in 350..470)
        assertEquals(0.toShort(), PadTouchMath.unpackStickY(justOutside))

        // Midpoint outside deadzone (60% of radius): scaled = (0.60 - 0.20) / 0.80 = 0.5 -> 16384
        val mid = PadTouchMath.computeStickPacked(60f, 0f, maxR, dz)
        assertEquals(16384.toShort(), PadTouchMath.unpackStickX(mid))
    }

    @Test
    fun stickRadialClampAndScreenYInversion() {
        val maxR = 100f
        val dz = 0.10f

        // Beyond max radius along +X -> clamped to 32767
        val rightClamp = PadTouchMath.computeStickPacked(250f, 0f, maxR, dz)
        assertEquals(Short.MAX_VALUE, PadTouchMath.unpackStickX(rightClamp))
        assertEquals(0.toShort(), PadTouchMath.unpackStickY(rightClamp))

        // Screen up (dy < 0) -> +32767 in XInput
        val upClamp = PadTouchMath.computeStickPacked(0f, -200f, maxR, dz)
        assertEquals(0.toShort(), PadTouchMath.unpackStickX(upClamp))
        assertEquals(Short.MAX_VALUE, PadTouchMath.unpackStickY(upClamp))

        // Screen down (dy > 0) -> -32767 in XInput
        val downClamp = PadTouchMath.computeStickPacked(0f, 200f, maxR, dz)
        assertEquals(0.toShort(), PadTouchMath.unpackStickX(downClamp))
        assertEquals((-Short.MAX_VALUE).toShort(), PadTouchMath.unpackStickY(downClamp))

        // Diagonal beyond circle (dx = 150, dy = -150) -> magnitude clamped to ~32767 (~23170 each)
        val diagClamp = PadTouchMath.computeStickPacked(150f, -150f, maxR, dz)
        val x = PadTouchMath.unpackStickX(diagClamp).toDouble()
        val y = PadTouchMath.unpackStickY(diagClamp).toDouble()
        assertEquals(x, y, 1.0)
        val mag = hypot(x, y)
        assertEquals(Short.MAX_VALUE.toDouble(), mag, 2.0)

        // Invalid radius -> 0
        assertEquals(0L, PadTouchMath.computeStickPacked(50f, 50f, 0f, dz))
    }

    @Test
    fun dpad8WayCardinalsDiagonalsAndDeadzone() {
        val dz = 20f

        // Deadzone center and boundary
        assertEquals(PadButtons.NONE, PadTouchMath.computeDpad8Way(0f, 0f, dz))
        assertEquals(PadButtons.NONE, PadTouchMath.computeDpad8Way(10f, -10f, dz))
        assertEquals(PadButtons.NONE, PadTouchMath.computeDpad8Way(20f, 0f, dz))

        // Cardinals
        assertEquals(PadButtons.D_RIGHT, PadTouchMath.computeDpad8Way(50f, 0f, dz))
        assertEquals(PadButtons.D_UP, PadTouchMath.computeDpad8Way(0f, -50f, dz))
        assertEquals(PadButtons.D_LEFT, PadTouchMath.computeDpad8Way(-50f, 0f, dz))
        assertEquals(PadButtons.D_DOWN, PadTouchMath.computeDpad8Way(0f, 50f, dz))

        // Diagonals
        assertEquals(PadButtons.D_UP or PadButtons.D_RIGHT, PadTouchMath.computeDpad8Way(40f, -40f, dz))
        assertEquals(PadButtons.D_UP or PadButtons.D_LEFT, PadTouchMath.computeDpad8Way(-40f, -40f, dz))
        assertEquals(PadButtons.D_DOWN or PadButtons.D_LEFT, PadTouchMath.computeDpad8Way(-40f, 40f, dz))
        assertEquals(PadButtons.D_DOWN or PadButtons.D_RIGHT, PadTouchMath.computeDpad8Way(40f, 40f, dz))

        // Sector edge check: ~20 deg is still D_RIGHT, ~25 deg is D_UP | D_RIGHT
        assertEquals(PadButtons.D_RIGHT, PadTouchMath.computeDpad8Way(100f, -36f, dz))
        assertEquals(PadButtons.D_UP or PadButtons.D_RIGHT, PadTouchMath.computeDpad8Way(100f, -47f, dz))
    }

    @Test
    fun triggerAndMultitouchTrackerByPointerId() {
        assertEquals(0, PadTouchMath.computeTrigger(false))
        assertEquals(255, PadTouchMath.computeTrigger(true))
        assertEquals(0, PadTouchMath.computeTriggerAnalog(-0.2f))
        assertEquals(128, PadTouchMath.computeTriggerAnalog(0.5f))
        assertEquals(255, PadTouchMath.computeTriggerAnalog(1.5f))

        val tracker = ControllerTouchTracker()
        tracker.layout.update(2000f, 1000f)
        val layout = tracker.layout

        // Pointer 1 presses A
        assertTrue(tracker.onPointerDown(1L, layout.aCx, layout.aCy))
        assertEquals(PadButtons.A, tracker.buttons)
        // Moving inside A does not emit redundant state change
        assertFalse(tracker.onPointerMove(1L, layout.aCx + 2f, layout.aCy + 2f))

        // Pointer 2 presses RT
        assertTrue(tracker.onPointerDown(2L, (layout.rtLeft + layout.rtRight) / 2f, (layout.rtTop + layout.rtBottom) / 2f))
        assertEquals(255, tracker.rightTrigger)

        // Pointer 3 engages left stick at full right and drags outside stick circle
        assertTrue(tracker.onPointerDown(3L, layout.leftStickCx + layout.stickRadius * 0.5f, layout.leftStickCy))
        assertTrue(tracker.onPointerMove(3L, layout.leftStickCx + layout.stickRadius * 2f, layout.leftStickCy))
        assertEquals(Short.MAX_VALUE, tracker.leftX)
        assertEquals(0.toShort(), tracker.leftY)

        // Pointer 4 engages d-pad diagonal up-left
        assertTrue(tracker.onPointerDown(4L, layout.dpadCx - layout.dpadRadius * 0.5f, layout.dpadCy - layout.dpadRadius * 0.5f))
        val pad = tracker.snapshotPadState()
        assertEquals(PadButtons.A or PadButtons.D_UP or PadButtons.D_LEFT, pad.buttons)
        assertEquals(Short.MAX_VALUE, pad.leftX)
        assertEquals(255, pad.rightTrigger)

        // Lifting pointer 1 releases A while keeping others active
        assertTrue(tracker.onPointerUp(1L))
        assertEquals(PadButtons.D_UP or PadButtons.D_LEFT, tracker.buttons)
        assertEquals(Short.MAX_VALUE, tracker.leftX)
        assertEquals(255, tracker.rightTrigger)

        // Reset clears all
        assertTrue(tracker.resetAll())
        assertEquals(PadState.NEUTRAL, tracker.snapshotPadState())

        // Left center -> BACK, right center -> START
        assertTrue(layout.backRight < layout.startLeft)
        assertTrue(tracker.onPointerDown(5L, (layout.backLeft + layout.backRight) / 2f, (layout.backTop + layout.backBottom) / 2f))
        assertEquals(PadButtons.BACK, tracker.buttons)
        assertTrue(tracker.onPointerUp(5L))
        assertTrue(tracker.onPointerDown(6L, (layout.startLeft + layout.startRight) / 2f, (layout.startTop + layout.startBottom) / 2f))
        assertEquals(PadButtons.START, tracker.buttons)
        assertTrue(tracker.onPointerUp(6L))
    }
}
