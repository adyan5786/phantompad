package io.github.adyan5786.phantompad.core.pad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class WideControllerLayoutTests {

    @Test
    fun allWidgetsLieInsideUnitBounds() {
        for (w in WideControllerLayout.WIDGETS) {
            val left = w.cx - w.w * 0.5f
            val right = w.cx + w.w * 0.5f
            val top = w.cy - w.h * 0.5f
            val bottom = w.cy + w.h * 0.5f
            assertTrue("${w.id} left=$left < 0", left >= 0f)
            assertTrue("${w.id} right=$right > 1", right <= 1f)
            assertTrue("${w.id} top=$top < 0", top >= 0f)
            assertTrue("${w.id} bottom=$bottom > 1", bottom <= 1f)
        }
    }

    @Test
    fun noTwoWidgetsOverlapBeyondTolerance() {
        val tol = 0.03f
        val widgets = WideControllerLayout.WIDGETS
        for (i in widgets.indices) {
            val a = widgets[i]
            val aL = a.cx - a.w * 0.5f
            val aR = a.cx + a.w * 0.5f
            val aT = a.cy - a.h * 0.5f
            val aB = a.cy + a.h * 0.5f
            for (j in i + 1 until widgets.size) {
                val b = widgets[j]
                val bL = b.cx - b.w * 0.5f
                val bR = b.cx + b.w * 0.5f
                val bT = b.cy - b.h * 0.5f
                val bB = b.cy + b.h * 0.5f

                val overlapX = min(aR, bR) - max(aL, bL)
                val overlapY = min(aB, bB) - max(aT, bT)
                val overlaps = overlapX > tol && overlapY > tol
                assertFalse("${a.id} and ${b.id} overlap ($overlapX x $overlapY)", overlaps)
            }
        }
    }

    @Test
    fun trackerHandlesWideDpadStickClicksAndGyroToggle() {
        val tracker = ControllerTouchTracker(layoutId = LayoutId.WIDE)
        assertTrue(tracker.wideLayout.update(1920f, 1080f))

        // D-pad up
        assertTrue(tracker.onPointerDown(1L, 0.133f * 1920f, 0.248f * 1080f))
        assertEquals(PadButtons.D_UP, tracker.buttons)
        assertTrue(tracker.onPointerUp(1L))
        assertEquals(0, tracker.buttons)

        // LS click
        assertTrue(tracker.onPointerDown(2L, 0.380f * 1920f, 0.496f * 1080f))
        assertEquals(PadButtons.L_STICK, tracker.buttons)
        assertTrue(tracker.onPointerUp(2L))

        // Gyro toggle (UI-only, does not change PadState)
        assertFalse(tracker.gyroEnabled)
        assertFalse(tracker.onPointerDown(3L, 0.499f * 1920f, 0.102f * 1080f))
        assertTrue(tracker.gyroEnabled)
    }

    @Test
    fun leftCenterMapsToBackAndRightCenterMapsToStart() {
        val tracker = ControllerTouchTracker(layoutId = LayoutId.WIDE)
        assertTrue(tracker.wideLayout.update(1920f, 1080f))

        // Left center -> BACK
        assertTrue(tracker.onPointerDown(1L, 0.340f * 1920f, 0.329f * 1080f))
        assertEquals(PadButtons.BACK, tracker.buttons)
        assertTrue(tracker.onPointerUp(1L))
        assertEquals(0, tracker.buttons)

        // Right center -> START
        assertTrue(tracker.onPointerDown(2L, 0.644f * 1920f, 0.328f * 1080f))
        assertEquals(PadButtons.START, tracker.buttons)
        assertTrue(tracker.onPointerUp(2L))
        assertEquals(0, tracker.buttons)
    }
}
