package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
import io.github.adyan5786.phantompad.core.protocol.KeyboardModifiers
import io.github.adyan5786.phantompad.core.protocol.MouseButtons
import io.github.adyan5786.phantompad.core.protocol.PcKeyCode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DpadAndMultiTouchTests {

    @Test
    fun dpad8WayRadialAndAngularHysteresisPreventsFlicker() {
        val dz = 20f
        val angHyst = 6f
        val radHyst = 0.15f // exit at 17f

        // Enter D_RIGHT above deadzone
        var state = DpadMath.compute8Way(21f, 0f, PadButtons.NONE, dz, angHyst, radHyst)
        assertEquals(PadButtons.D_RIGHT, state)

        // Radial jitter back to 18f (between 17f and 20f) holds D_RIGHT
        state = DpadMath.compute8Way(18f, 0f, state, dz, angHyst, radHyst)
        assertEquals(PadButtons.D_RIGHT, state)

        // Drop to 16.5f (<= 17f) exits to NONE
        state = DpadMath.compute8Way(16.5f, 0f, state, dz, angHyst, radHyst)
        assertEquals(PadButtons.NONE, state)

        // Angular hysteresis around 22.5 deg boundary (sticky up to 28.5 deg)
        state = DpadMath.compute8Way(100f, 0f, PadButtons.NONE, dz, angHyst, radHyst)
        assertEquals(PadButtons.D_RIGHT, state)
        val jitterAnglesDeg = listOf(22.0, 23.0, 25.0, 21.5, 26.0, 20.0, 27.0)
        for (deg in jitterAnglesDeg) {
            val rad = deg * PI / 180.0
            val dx = (100.0 * cos(rad)).toFloat()
            val dy = (-100.0 * sin(rad)).toFloat()
            state = DpadMath.compute8Way(dx, dy, state, dz, angHyst, radHyst)
            assertEquals("Flickered at $deg deg", PadButtons.D_RIGHT, state)
        }

        // Cross past 28.5 deg -> switches to UP|RIGHT
        val pastRad = 30.0 * PI / 180.0
        state = DpadMath.compute8Way(
            (100.0 * cos(pastRad)).toFloat(),
            (-100.0 * sin(pastRad)).toFloat(),
            state,
            dz,
            angHyst,
            radHyst,
        )
        assertEquals(PadButtons.D_UP or PadButtons.D_RIGHT, state)

        // Wrap-around check at +/-180 deg for D_LEFT
        var leftState = DpadMath.compute8Way(-100f, 0f, PadButtons.NONE, dz, angHyst, radHyst)
        assertEquals(PadButtons.D_LEFT, leftState)
        for (deg in listOf(156.0, -156.0, 179.0, -179.0, 155.0, -155.0)) {
            val rad = deg * PI / 180.0
            leftState = DpadMath.compute8Way(
                (100.0 * cos(rad)).toFloat(),
                (-100.0 * sin(rad)).toFloat(),
                leftState,
                dz,
                angHyst,
                radHyst,
            )
            assertEquals("D_LEFT flickered at $deg deg", PadButtons.D_LEFT, leftState)
        }
    }

    @Test
    fun stickTouchZoneLargerThanVisualBaseAndOverlapPriority() {
        val leftStickSpec = StickSpec(
            baseCx = 200f,
            baseCy = 500f,
            baseRadius = 60f,
            touchZone = RectZone(40f, 340f, 360f, 660f), // 320x320 = 102,400 area
            originMode = StickOriginMode.RELATIVE,
            travelRadius = 60f,
            deadzone = 0.1f,
        )
        val widgets = arrayOf<InputWidget>(
            StickWidget(id = 1, zOrder = 10, target = StickTarget.LEFT, spec = leftStickSpec),
            // Smaller button INSIDE the stick touch zone, even with lower zOrder!
            ButtonWidget(id = 2, zOrder = 0, hitShape = CircleZone(320f, 380f, 30f), buttonMask = PadButtons.L_STICK),
            // Equal-area overlapping chord button with higher zOrder
            ButtonWidget.chord(id = 3, hitShape = RectZone(500f, 500f, 600f, 600f), PadButtons.LB, PadButtons.RB, zOrder = 5),
            ButtonWidget(id = 4, zOrder = 1, hitShape = RectZone(500f, 500f, 600f, 600f), buttonMask = PadButtons.A),
        )

        val processor = MultiTouchProcessor(widgets)

        // Touch inside stick's rectangular touchZone (70, 370) outside base circle (r=60 around 200,500) -> engages stick
        processor.onPointerDown(1L, 70f, 370f)
        assertEquals(1, processor.ownerWidgetId(1L))
        assertTrue(processor.onPointerMove(1L, 130f, 370f))
        assertEquals(32767.toShort(), processor.leftX)
        processor.onPointerUp(1L)

        // Touch on smaller L_STICK button inside stick zone -> smaller area wins despite lower zOrder
        assertTrue(processor.onPointerDown(2L, 320f, 380f))
        assertEquals(2, processor.ownerWidgetId(2L))
        assertEquals(PadButtons.L_STICK, processor.buttons)
        assertEquals(0.toShort(), processor.leftX)
        processor.onPointerUp(2L)

        // Equal-area overlap -> higher zOrder wins (chord LB|RB)
        assertTrue(processor.onPointerDown(3L, 550f, 550f))
        assertEquals(3, processor.ownerWidgetId(3L))
        assertEquals(PadButtons.LB or PadButtons.RB, processor.buttons)
        processor.onPointerUp(3L)
    }

    @Test
    fun tenSimultaneousPointersOwnershipAndChords() {
        val widgets = arrayOf<InputWidget>(
            StickWidget(
                id = 1,
                target = StickTarget.LEFT,
                spec = StickSpec(150f, 500f, 60f, RectZone(50f, 400f, 250f, 600f), StickOriginMode.RELATIVE, 50f, 0.1f),
            ),
            StickWidget(
                id = 2,
                target = StickTarget.RIGHT,
                spec = StickSpec(750f, 500f, 60f, RectZone(650f, 400f, 850f, 600f), StickOriginMode.FIXED, 50f, 0.1f),
            ),
            DpadWidget(id = 3, hitShape = CircleZone(350f, 500f, 80f), cx = 350f, cy = 500f, deadzoneRadius = 15f),
            TriggerWidget(
                id = 4,
                hitShape = RectZone(50f, 50f, 150f, 250f),
                spec = TriggerSpec(TriggerTarget.LEFT, TriggerMode.SLIDER, SliderAxis.VERTICAL_DOWN),
            ),
            TriggerWidget(
                id = 5,
                hitShape = RectZone(750f, 50f, 850f, 250f),
                spec = TriggerSpec(TriggerTarget.RIGHT, TriggerMode.BUTTON),
            ),
            ButtonWidget(id = 6, hitShape = CircleZone(900f, 400f, 30f), buttonMask = PadButtons.A),
            ButtonWidget(id = 7, hitShape = CircleZone(970f, 400f, 30f), buttonMask = PadButtons.B),
            ButtonWidget(id = 8, hitShape = CircleZone(900f, 470f, 30f), buttonMask = PadButtons.X),
            ButtonWidget.chord(id = 9, hitShape = CircleZone(970f, 470f, 30f), PadButtons.LB, PadButtons.RB),
            ButtonWidget(id = 10, hitShape = CircleZone(500f, 100f, 30f), buttonMask = PadButtons.START),
        )

        val p = MultiTouchProcessor(widgets)
        // 10 simultaneous pointers: 9 widgets + 1 background miss (pointer 100)
        p.onPointerDown(10L, 100f, 400f) // Left stick
        p.onPointerDown(20L, 750f, 450f) // Right stick (FIXED, +50 up)
        p.onPointerDown(30L, 390f, 500f) // Dpad right
        p.onPointerDown(40L, 100f, 150f) // LT slider midpoint (128)
        p.onPointerDown(50L, 800f, 100f) // RT button (255)
        p.onPointerDown(60L, 900f, 400f) // A
        p.onPointerDown(70L, 970f, 400f) // B
        p.onPointerDown(80L, 900f, 470f) // X
        p.onPointerDown(90L, 970f, 470f) // Chord LB|RB
        p.onPointerDown(100L, 500f, 300f) // Background miss

        // Move pointer 10 (left stick) outside its zone and onto button A -> still owned by left stick!
        p.onPointerMove(10L, 900f, 400f)
        assertEquals(1, p.ownerWidgetId(10L))
        assertEquals(32767.toShort(), p.leftX)

        // Move background miss pointer 100 onto START -> still owns nothing!
        assertFalse(p.onPointerMove(100L, 500f, 100f))
        assertEquals(MultiTouchProcessor.NO_WIDGET, p.ownerWidgetId(100L))

        val state = p.snapshotPadState()
        assertEquals(
            PadButtons.A or PadButtons.B or PadButtons.X or PadButtons.LB or PadButtons.RB or PadButtons.D_RIGHT,
            state.buttons,
        )
        assertEquals(32767.toShort(), state.leftX)
        assertEquals(32767.toShort(), state.rightY)
        assertEquals(128, state.leftTrigger)
        assertEquals(255, state.rightTrigger)

        // Lift chord pointer 90 -> only LB|RB clear
        assertTrue(p.onPointerUp(90L))
        assertEquals(PadButtons.A or PadButtons.B or PadButtons.X or PadButtons.D_RIGHT, p.buttons)

        assertTrue(p.resetAll())
        assertEquals(PadState.NEUTRAL, p.snapshotPadState())
    }

    @Test
    fun multiTouchHotPathAllocatesZeroBytes() {
        val widgets = arrayOf<InputWidget>(
            StickWidget(1, 0, StickTarget.LEFT, StickSpec(200f, 500f, 80f)),
            DpadWidget(2, 0, CircleZone(400f, 500f, 80f), 400f, 500f),
            ButtonWidget(3, 0, CircleZone(700f, 500f, 40f), PadButtons.A),
            TriggerWidget(4, 0, RectZone(50f, 50f, 150f, 200f), TriggerSpec(TriggerTarget.LEFT, TriggerMode.SLIDER)),
        )
        val processor = MultiTouchProcessor(widgets)
        processor.onPointerDown(1L, 200f, 500f)
        processor.onPointerDown(2L, 430f, 500f)
        var toggle = false

        val bytes = AllocationProbe.minAllocatedBytes {
            toggle = !toggle
            val dx = if (toggle) 240f else 230f
            processor.onPointerMove(1L, dx, 480f)
            processor.onPointerMove(2L, 435f, if (toggle) 495f else 505f)
        }
        assertEquals("Expected 0-alloc multi-touch hot path", 0L, bytes)
    }

    @Test
    fun touchpadAndPcInputEmitExpectedEventsAndAllocateZeroBytes() {
        val acc = PcInputAccumulator()
        val keyOut = MutableKeyEvent()
        val mouseOut = MutableMouseState()
        val widgets = arrayOf<InputWidget>(
            TouchpadWidget(1, 0, RectZone(100f, 100f, 700f, 500f), sensitivity = 1.5f, tapToClick = true, twoFingerScroll = true, invertScroll = true),
            ButtonWidget(2, 0, RectZone(750f, 100f, 850f, 200f), PadButtons.NONE, pcKeyCode = PcKeyCode.ENTER.code, pcKeyModifiers = KeyboardModifiers.CTRL),
            ButtonWidget(3, 0, RectZone(750f, 250f, 850f, 350f), PadButtons.NONE, mouseButtonMask = MouseButtons.LEFT),
            ButtonWidget(4, 0, RectZone(750f, 400f, 850f, 500f), PadButtons.NONE, mouseMoveDx = 10f, mouseMoveDy = -5f),
        )
        val p = MultiTouchProcessor(widgets, pcInputSink = acc)

        // 1-finger tap -> left tap click
        p.onPointerDown(1L, 300f, 300f)
        p.onPointerUp(1L)
        assertTrue(acc.flushMouse(mouseOut))
        assertEquals(MouseButtons.LEFT, mouseOut.tapMask)

        // 1-finger fractional move accumulation
        p.onPointerDown(2L, 300f, 300f)
        p.onPointerMove(2L, 300.5f, 300f) // 0.75 px -> accumulated
        assertFalse(acc.hasMouseUpdate)
        p.onPointerMove(2L, 301.0f, 300f) // +0.75 = 1.5 px -> emit 1, keep 0.5
        assertTrue(acc.flushMouse(mouseOut))
        assertEquals(1, mouseOut.dx)
        assertEquals(0, mouseOut.dy)
        p.onPointerUp(2L)

        // 2-finger scroll (invertScroll=true)
        p.onPointerDown(3L, 300f, 300f)
        p.onPointerDown(4L, 340f, 300f)
        p.onPointerMove(3L, 300f, 310f)
        p.onPointerMove(4L, 340f, 310f)
        assertTrue(acc.flushMouse(mouseOut))
        assertEquals(0, mouseOut.dx)
        assertEquals(0, mouseOut.dy)
        assertTrue(mouseOut.scrollY < 0)
        p.onPointerUp(3L)
        p.onPointerUp(4L)

        // Key down + mouse button down + releaseAll on cancel/reset
        p.onPointerDown(5L, 800f, 150f)
        p.onPointerDown(6L, 800f, 300f)
        p.onPointerDown(7L, 800f, 450f)
        assertTrue(acc.pollKeyEvent(keyOut))
        assertEquals(PcKeyCode.ENTER.code, keyOut.keyCode)
        assertEquals(KeyboardModifiers.CTRL, keyOut.modifiers)
        assertTrue(keyOut.isDown)
        assertTrue(acc.flushMouse(mouseOut))
        assertEquals(10, mouseOut.dx)
        assertEquals(-5, mouseOut.dy)
        assertEquals(MouseButtons.LEFT, mouseOut.buttons)

        p.resetAll()
        assertTrue(acc.pollKeyEvent(keyOut))
        assertEquals(PcKeyCode.ENTER.code, keyOut.keyCode)
        assertFalse(keyOut.isDown)
        assertTrue(acc.flushMouse(mouseOut))
        assertEquals(MouseButtons.NONE, mouseOut.buttons)

        // 0-alloc check on touchpad move + flush hot path
        acc.reset()
        p.onPointerDown(10L, 300f, 300f)
        var toggle = false
        val allocBytes = AllocationProbe.minAllocatedBytes {
            toggle = !toggle
            p.onPointerMove(10L, if (toggle) 320f else 300f, if (toggle) 315f else 300f)
            acc.flushMouse(mouseOut)
        }
        assertEquals("Expected 0-alloc touchpad delta hot path", 0L, allocBytes)
    }

    @Test
    fun touchpad_twoFingerTapEmitsRightClick() {
        val acc = PcInputAccumulator()
        val tp = TouchpadWidget(
            id = 5,
            zOrder = 0,
            hitShape = RectZone(0f, 0f, 600f, 400f),
            sensitivity = 1f,
            tapToClick = true,
            twoFingerScroll = true,
            invertScroll = false,
        )
        val p = MultiTouchProcessor(arrayOf(tp), pcInputSink = acc)
        val out = MutableMouseState()

        p.onPointerDown(1L, 100f, 100f)
        p.onPointerDown(2L, 160f, 100f)
        p.onPointerUp(2L)
        p.onPointerUp(1L)

        assertTrue(acc.flushMouse(out))
        assertEquals(MouseButtons.RIGHT, out.tapMask)
    }

    @Test
    fun pcInputAccumulator_fullRingRefusesDownPreservesUpAndStickyReleaseAll() {
        val acc = PcInputAccumulator()
        val out = MutableKeyEvent()

        // Fill ring completely with MAX_KEY_EVENTS DOWN events (including held keys).
        for (i in 1..PcInputAccumulator.MAX_KEY_EVENTS) {
            acc.onKeyEvent(keyCode = i, modifiers = 0, isDown = true)
        }
        assertEquals(PcInputAccumulator.MAX_KEY_EVENTS, acc.keyEventCount)

        // New DOWN while full is refused (does not evict anything).
        acc.onKeyEvent(keyCode = 99, modifiers = 0, isDown = true)
        assertEquals(PcInputAccumulator.MAX_KEY_EVENTS, acc.keyEventCount)

        // KEY UP while full is preserved in pendingUp buffer without evicting ring entries.
        acc.onKeyEvent(keyCode = 1, modifiers = 0, isDown = false)
        assertEquals(PcInputAccumulator.MAX_KEY_EVENTS + 1, acc.keyEventCount)

        // Duplicate KEY UP is deduplicated.
        acc.onKeyEvent(keyCode = 1, modifiers = 0, isDown = false)
        assertEquals(PcInputAccumulator.MAX_KEY_EVENTS + 1, acc.keyEventCount)

        // onReleaseAll while ring is full sets sticky flag and queues releases for remaining held keys.
        assertFalse(acc.pendingReleaseAll)
        acc.onReleaseAll()
        assertTrue(acc.pendingReleaseAll)
        assertTrue(acc.consumePendingReleaseAll())
        assertFalse(acc.pendingReleaseAll)

        val drained = ArrayList<Triple<Int, Int, Boolean>>()
        while (acc.pollKeyEvent(out)) {
            drained.add(Triple(out.keyCode, out.modifiers, out.isDown))
        }
        // All 32 original DOWNs preserved, refused key 99 absent, UP for key 1 preserved.
        assertEquals(PcInputAccumulator.MAX_KEY_EVENTS, drained.count { it.third })
        assertFalse(drained.any { it.first == 99 })
        assertTrue(drained.any { it.first == 1 && !it.third })
        // Remaining held keys (2..MAX_HELD_KEYS) also received UP.
        for (i in 2..PcInputAccumulator.MAX_HELD_KEYS) {
            assertTrue("Expected UP for held key $i", drained.any { it.first == i && !it.third })
        }
    }

    @Test
    fun pcButtons_highlightViaVisualVersionAndPressedStateWithoutSettingPadButtonsOrGuide() {
        val acc = PcInputAccumulator()
        val keyBtn = ButtonWidget(
            id = 1,
            zOrder = 0,
            hitShape = RectZone(0f, 0f, 100f, 60f),
            buttonMask = PadButtons.NONE,
            pcKeyCode = PcKeyCode.ESCAPE.code,
        )
        val mouseBtn = ButtonWidget(
            id = 2,
            zOrder = 0,
            hitShape = RectZone(120f, 0f, 220f, 60f),
            buttonMask = PadButtons.NONE,
            mouseButtonMask = MouseButtons.LEFT,
        )
        val moveBtn = ButtonWidget(
            id = 3,
            zOrder = 0,
            hitShape = RectZone(240f, 0f, 340f, 60f),
            buttonMask = PadButtons.NONE,
            mouseMoveDx = 10f,
            mouseMoveDy = -5f,
        )
        val p = MultiTouchProcessor(arrayOf(keyBtn, mouseBtn, moveBtn), pcInputSink = acc)
        assertEquals(PadState.NEUTRAL, p.snapshotPadState())
        assertEquals(0, p.buttons and PadButtons.GUIDE)

        val v0 = p.visualStateVersion
        p.onPointerDown(1L, 50f, 30f)
        assertTrue(p.isWidgetPressed(0))
        assertTrue(p.visualStateVersion > v0)
        assertEquals(PadButtons.NONE, p.buttons)
        assertEquals(0, p.buttons and PadButtons.GUIDE)

        val v1 = p.visualStateVersion
        p.onPointerUp(1L)
        assertFalse(p.isWidgetPressed(0))
        assertTrue(p.visualStateVersion > v1)

        val v2 = p.visualStateVersion
        p.onPointerDown(2L, 170f, 30f)
        assertTrue(p.isWidgetPressed(1))
        assertTrue(p.visualStateVersion > v2)
        assertEquals(PadButtons.NONE, p.buttons)
        p.onPointerUp(2L)
        assertFalse(p.isWidgetPressed(1))

        val v3 = p.visualStateVersion
        p.onPointerDown(3L, 290f, 30f)
        assertTrue(p.isWidgetPressed(2))
        assertTrue(p.visualStateVersion > v3)
        assertEquals(PadButtons.NONE, p.buttons)
        p.onPointerUp(3L)
        assertFalse(p.isWidgetPressed(2))
    }

    @Test
    fun touchpad_rightEdgeScrollStripEmitsVerticalScrollOnly_andZeroAlloc() {
        val acc = PcInputAccumulator()
        val tp = TouchpadWidget(
            id = 5,
            zOrder = 0,
            hitShape = RectZone(0f, 0f, 1000f, 400f),
            sensitivity = 1f,
            tapToClick = true,
            twoFingerScroll = true,
            invertScroll = false,
        )
        val p = MultiTouchProcessor(arrayOf(tp), pcInputSink = acc)
        val out = MutableMouseState()

        // Touch in right 15% strip (x = 920 >= 850) -> scrollY only, no dx/dy, no tap-to-click
        p.onPointerDown(1L, 920f, 100f)
        p.onPointerMove(1L, 940f, 150f)
        assertTrue(acc.flushMouse(out))
        assertEquals(0, out.dx)
        assertEquals(0, out.dy)
        assertEquals(0, out.scrollX)
        assertEquals(50, out.scrollY)
        p.onPointerUp(1L)
        assertFalse(acc.flushMouse(out))

        // Quick tap on right strip does NOT emit left-click tap
        p.onPointerDown(2L, 920f, 100f)
        p.onPointerUp(2L)
        assertFalse(acc.flushMouse(out))

        // invertScroll = true flips scrollY sign
        val tpInv = tp.copy(invertScroll = true)
        val pInv = MultiTouchProcessor(arrayOf(tpInv), pcInputSink = acc)
        pInv.onPointerDown(3L, 920f, 100f)
        pInv.onPointerMove(3L, 920f, 140f)
        assertTrue(acc.flushMouse(out))
        assertEquals(-40, out.scrollY)
        pInv.onPointerUp(3L)

        // Two-finger scroll on main area continues to work
        p.onPointerDown(4L, 200f, 100f)
        p.onPointerDown(5L, 260f, 100f)
        p.onPointerMove(4L, 200f, 140f)
        p.onPointerMove(5L, 260f, 140f)
        assertTrue(acc.flushMouse(out))
        assertEquals(0, out.dx)
        assertEquals(0, out.dy)
        assertEquals(40, out.scrollY)
        p.onPointerUp(4L)
        p.onPointerUp(5L)

        // Zero-allocation check on right-edge scroll strip hot path
        p.onPointerDown(6L, 920f, 200f)
        var toggle = false
        val allocBytes = AllocationProbe.minAllocatedBytes {
            toggle = !toggle
            p.onPointerMove(6L, 920f, if (toggle) 225f else 200f)
            acc.flushMouse(out)
        }
        p.onPointerUp(6L)
        assertEquals("Expected 0-alloc touchpad scroll-strip hot path", 0L, allocBytes)
    }

    @Test
    fun touchpadDoubleTapAndDragLatchesReleasesCancelsAndTimesOutWithZeroAlloc() {
        val fakeClock = io.github.adyan5786.phantompad.core.time.FakeClock()
        fakeClock.advanceMs(1_000L)
        val acc = PcInputAccumulator()
        val out = MutableMouseState()
        val tp = TouchpadWidget(
            id = 1,
            hitShape = RectZone(0f, 0f, 1000f, 500f),
            sensitivity = 1.0f,
            tapToClick = true,
            twoFingerScroll = true,
            invertScroll = false,
        )
        val p = MultiTouchProcessor(arrayOf(tp), pcInputSink = acc, clock = fakeClock)

        // Tap 1 -> deferred (no immediate LEFT tap so double-tap-drag won't maximize title bar)
        p.onPointerDown(1L, 300f, 200f)
        p.onPointerUp(1L)
        assertTrue(p.hasPendingTap)
        assertFalse(acc.flushMouse(out))
        assertEquals(0, p.heldMouseButtons)

        // Second touch within 220ms cancels pending tap and latches ONE LEFT DOWN for drag
        fakeClock.advanceMs(150L)
        p.onPointerDown(2L, 300f, 200f)
        assertFalse(p.hasPendingTap)
        assertEquals(io.github.adyan5786.phantompad.core.protocol.MouseButtons.LEFT, p.heldMouseButtons)
        p.onPointerMove(2L, 340f, 210f)
        assertTrue(acc.flushMouse(out))
        assertEquals(40, out.dx)
        assertEquals(10, out.dy)
        assertEquals(io.github.adyan5786.phantompad.core.protocol.MouseButtons.LEFT, out.buttons)
        assertEquals(0, out.tapMask)

        // Lifting releases LEFT cleanly without emitting a duplicate tap
        p.onPointerUp(2L)
        assertEquals(0, p.heldMouseButtons)
        assertTrue(acc.flushMouse(out))
        assertEquals(0, out.buttons)
        assertEquals(0, out.tapMask)

        // Single tap emits LEFT after DOUBLE_TAP_WINDOW_NS via flushPendingTaps
        fakeClock.advanceMs(500L)
        p.onPointerDown(3L, 300f, 200f)
        p.onPointerUp(3L)
        assertTrue(p.hasPendingTap)
        assertFalse(p.flushPendingTaps())
        fakeClock.advanceMs(220L)
        assertTrue(p.flushPendingTaps())
        assertFalse(p.hasPendingTap)
        assertTrue(acc.flushMouse(out))
        assertEquals(io.github.adyan5786.phantompad.core.protocol.MouseButtons.LEFT, out.tapMask)

        // resetAll clears latched drag and pending tap
        fakeClock.advanceMs(500L)
        p.onPointerDown(4L, 300f, 200f)
        p.onPointerUp(4L)
        assertTrue(p.hasPendingTap)
        fakeClock.advanceMs(100L)
        p.onPointerDown(5L, 300f, 200f)
        assertEquals(io.github.adyan5786.phantompad.core.protocol.MouseButtons.LEFT, p.heldMouseButtons)
        p.resetAll()
        assertFalse(p.hasPendingTap)
        assertEquals(0, p.heldMouseButtons)
        acc.reset()

        // Second touch after >220ms flushes the expired first tap and does NOT latch drag
        fakeClock.advanceMs(500L)
        p.onPointerDown(6L, 300f, 200f)
        p.onPointerUp(6L)
        assertTrue(p.hasPendingTap)
        fakeClock.advanceMs(300L)
        p.onPointerDown(7L, 300f, 200f)
        assertEquals(0, p.heldMouseButtons)
        assertTrue(acc.flushMouse(out))
        assertEquals(io.github.adyan5786.phantompad.core.protocol.MouseButtons.LEFT, out.tapMask)
        p.onPointerUp(7L)
        p.resetAll()
        acc.reset()

        // 0-alloc check for double-tap-and-drag sequence
        var step = 0
        val allocBytes = AllocationProbe.minAllocatedBytes {
            step++
            val baseId = step * 10L
            fakeClock.advanceMs(500L)
            p.onPointerDown(baseId, 300f, 200f)
            p.onPointerUp(baseId)
            fakeClock.advanceMs(100L)
            p.onPointerDown(baseId + 1L, 300f, 200f)
            p.onPointerMove(baseId + 1L, 320f, 205f)
            p.onPointerUp(baseId + 1L)
            acc.flushMouse(out)
        }
        assertEquals("Expected 0-alloc touchpad double-tap-and-drag hot path", 0L, allocBytes)
    }

    @Test
    fun hardwareKeyBindingsMergeWithTouchEmitPcEventsResetAllAndAreZeroAlloc() {
        val acc = PcInputAccumulator()
        val keyOut = MutableKeyEvent()
        val mouseOut = MutableMouseState()
        val touchA = ButtonWidget(
            id = 1,
            zOrder = 0,
            hitShape = RectZone(0f, 0f, 100f, 100f),
            buttonMask = PadButtons.A,
        )
        val bindings = listOf(
            io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding(
                keyCode = io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist.KEYCODE_VOLUME_UP,
                label = "Vol Up",
                action = io.github.adyan5786.phantompad.core.layout.LayoutAction.GamepadButton(
                    io.github.adyan5786.phantompad.core.layout.GamepadButtonId.RB,
                ),
            ),
            io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding(
                keyCode = io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist.KEYCODE_VOLUME_DOWN,
                label = "Vol Down",
                action = io.github.adyan5786.phantompad.core.layout.LayoutAction.Trigger(TriggerTarget.RIGHT),
            ),
            io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding(
                keyCode = io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist.KEYCODE_BUTTON_L1,
                label = "L1",
                action = io.github.adyan5786.phantompad.core.layout.LayoutAction.Key("SPACE", listOf("SHIFT")),
            ),
            io.github.adyan5786.phantompad.core.layout.HardwareKeyBinding(
                keyCode = io.github.adyan5786.phantompad.core.layout.HardwareKeyAllowlist.KEYCODE_BUTTON_R1,
                label = "R1",
                action = io.github.adyan5786.phantompad.core.layout.LayoutAction.MouseButton("LEFT"),
            ),
        )
        val p = MultiTouchProcessor(arrayOf(touchA), pcInputSink = acc, hardwareBindings = bindings)

        assertTrue(p.hasHardwareBinding(24))
        assertFalse(p.hasHardwareBinding(26))

        // Touch A + hardware RB + hardware RT merge cleanly
        p.onPointerDown(1L, 50f, 50f)
        assertTrue(p.onHardwareKeyDown(24))
        assertTrue(p.onHardwareKeyDown(25))
        assertEquals(PadButtons.A or PadButtons.RB, p.buttons)
        assertEquals(255, p.rightTrigger)

        // Repeat down is ignored
        assertFalse(p.onHardwareKeyDown(24))

        // Release hardware RB keeps touch A held
        assertTrue(p.onHardwareKeyUp(24))
        assertEquals(PadButtons.A, p.buttons)
        assertEquals(255, p.rightTrigger)

        // Hardware PC key & mouse button events (PadState unchanged, so return value is false)
        assertFalse(p.onHardwareKeyDown(102))
        assertTrue(acc.pollKeyEvent(keyOut))
        assertEquals(PcKeyCode.SPACE.code, keyOut.keyCode)
        assertEquals(io.github.adyan5786.phantompad.core.protocol.KeyboardModifiers.SHIFT, keyOut.modifiers)
        assertTrue(keyOut.isDown)

        assertFalse(p.onHardwareKeyDown(103))
        assertEquals(MouseButtons.LEFT, p.heldMouseButtons)
        assertTrue(acc.flushMouse(mouseOut))
        assertEquals(MouseButtons.LEFT, mouseOut.buttons)

        // resetAll releases held hardware pad, trigger, PC key, and mouse button
        assertTrue(p.resetAll())
        assertEquals(PadButtons.NONE, p.buttons)
        assertEquals(0, p.rightTrigger)
        assertEquals(MouseButtons.NONE, p.heldMouseButtons)
        assertTrue(acc.consumePendingReleaseAll())
        assertTrue(acc.pollKeyEvent(keyOut))
        assertFalse(keyOut.isDown)
        assertEquals(PcKeyCode.SPACE.code, keyOut.keyCode)
        acc.flushMouse(mouseOut)

        // 0-alloc hot path check
        val allocBytes = AllocationProbe.minAllocatedBytes {
            p.onHardwareKeyDown(24)
            p.onHardwareKeyUp(24)
            p.onHardwareKeyDown(25)
            p.onHardwareKeyUp(25)
            p.onHardwareKeyDown(102)
            p.onHardwareKeyUp(102)
            acc.pollKeyEvent(keyOut)
            acc.pollKeyEvent(keyOut)
        }
        assertEquals("Expected 0-alloc hardware key down/up hot path", 0L, allocBytes)
    }

    @Test
    fun stickyTriggerButtonAndSliderLockUnlockResetAllAndZeroAlloc() {
        val widgets = arrayOf<InputWidget>(
            TriggerWidget(
                id = 1,
                hitShape = RectZone(0f, 0f, 100f, 200f),
                spec = TriggerSpec(TriggerTarget.LEFT, TriggerMode.BUTTON, sticky = true),
            ),
            TriggerWidget(
                id = 2,
                hitShape = RectZone(200f, 0f, 300f, 200f),
                spec = TriggerSpec(
                    TriggerTarget.RIGHT,
                    TriggerMode.SLIDER,
                    SliderAxis.VERTICAL_DOWN,
                    deadzone = 0.20f,
                    sticky = true,
                ),
            ),
        )
        val p = MultiTouchProcessor(widgets)

        // BUTTON sticky: press latches 255 across up; next press clears to 0 immediately
        assertTrue(p.onPointerDown(1L, 50f, 100f))
        assertEquals(255, p.leftTrigger)
        assertTrue(p.isTriggerLocked(0))
        assertTrue(p.isWidgetPressed(0))
        assertFalse(p.onPointerUp(1L))
        assertEquals(255, p.leftTrigger)
        assertTrue(p.isTriggerLocked(0))

        assertTrue(p.onPointerDown(2L, 50f, 100f))
        assertEquals(0, p.leftTrigger)
        assertFalse(p.isTriggerLocked(0))
        assertFalse(p.onPointerUp(2L))
        assertEquals(0, p.leftTrigger)

        // SLIDER sticky: drag to midpoint (60% -> (0.6-0.2)/0.8 = 0.5 -> 128), lift -> locked at 128
        p.onPointerDown(3L, 250f, 40f)
        assertEquals(0, p.rightTrigger)
        assertTrue(p.onPointerMove(3L, 250f, 120f))
        assertEquals(128, p.rightTrigger)
        p.onPointerUp(3L)
        assertEquals(128, p.rightTrigger)
        assertTrue(p.isTriggerLocked(1))
        assertEquals(128, p.stickyTriggerValue(1))
        assertTrue(p.isWidgetPressed(1))

        // Tapping an already-locked sticky SLIDER clears lock to 0
        p.onPointerDown(4L, 250f, 180f)
        assertTrue(p.onPointerUp(4L))
        assertEquals(0, p.rightTrigger)
        assertFalse(p.isTriggerLocked(1))

        // Dragging back into deadzone clears lock to 0 on release
        p.onPointerDown(5L, 250f, 120f)
        assertEquals(128, p.rightTrigger)
        p.onPointerMove(5L, 250f, 20f)
        assertEquals(0, p.rightTrigger)
        p.onPointerUp(5L)
        assertEquals(0, p.rightTrigger)
        assertFalse(p.isTriggerLocked(1))

        // resetAll clears both sticky BUTTON and sticky SLIDER locks
        p.onPointerDown(6L, 50f, 100f)
        p.onPointerUp(6L)
        p.onPointerDown(7L, 250f, 160f)
        p.onPointerUp(7L)
        assertTrue(p.isTriggerLocked(0))
        assertTrue(p.isTriggerLocked(1))
        assertTrue(p.resetAll())
        assertEquals(0, p.leftTrigger)
        assertEquals(0, p.rightTrigger)
        assertFalse(p.isTriggerLocked(0))
        assertFalse(p.isTriggerLocked(1))

        // 0-alloc check on sticky trigger hot path
        var toggle = false
        val allocBytes = AllocationProbe.minAllocatedBytes {
            toggle = !toggle
            p.onPointerDown(10L, 50f, 100f)
            p.onPointerUp(10L)
            p.onPointerDown(11L, 250f, if (toggle) 120f else 160f)
            p.onPointerMove(11L, 250f, if (toggle) 140f else 100f)
            p.onPointerUp(11L)
            p.isTriggerLocked(1)
            p.triggerValue(1)
        }
        assertEquals("Expected 0-alloc sticky trigger hot path", 0L, allocBytes)
    }

    @Test
    fun horizontalRightStickySliderHairTriggerAndStartEdgeUnlock() {
        val widgets = arrayOf<InputWidget>(
            TriggerWidget(
                id = 1,
                hitShape = RectZone(100f, 20f, 300f, 80f), // 200x60 wide pill
                spec = TriggerSpec(
                    target = TriggerTarget.LEFT,
                    mode = TriggerMode.SLIDER,
                    axis = SliderAxis.HORIZONTAL_RIGHT,
                    deadzone = 0.10f,
                    sticky = true,
                    hairTriggerThreshold = 0.70f,
                ),
            ),
        )
        val p = MultiTouchProcessor(widgets)

        // Drag from left to midpoint (x=180 => 0.40 => (0.40-0.10)/(0.70-0.10) = 0.50 => 128)
        p.onPointerDown(1L, 120f, 50f)
        assertEquals(0, p.leftTrigger)
        assertEquals(0, p.triggerValue(0))
        assertTrue(p.onPointerMove(1L, 180f, 50f))
        assertEquals(128, p.leftTrigger)
        assertEquals(128, p.triggerValue(0))

        // Drag to hair-trigger threshold (x=240 => 0.70 => 255)
        assertTrue(p.onPointerMove(1L, 240f, 50f))
        assertEquals(255, p.leftTrigger)
        assertEquals(255, p.triggerValue(0))

        // Lift at 255 -> locked at 255
        p.onPointerUp(1L)
        assertTrue(p.isTriggerLocked(0))
        assertEquals(255, p.leftTrigger)
        assertEquals(255, p.triggerValue(0))

        // Dragging back near start edge (x=122 => rawProg=0.11 <= 0.12) clears lock to 0
        p.onPointerDown(2L, 200f, 50f)
        assertTrue(p.onPointerMove(2L, 122f, 50f))
        p.onPointerUp(2L)
        assertFalse(p.isTriggerLocked(0))
        assertEquals(0, p.leftTrigger)
        assertEquals(0, p.triggerValue(0))

        // Dragging to 128, lifting flips isTriggerLocked false -> true AND increments visualStateVersion
        // even when numeric triggerValue stays 128.
        p.onPointerDown(3L, 180f, 50f)
        assertEquals(128, p.triggerValue(0))
        assertFalse(p.isTriggerLocked(0))
        val verBeforeUp = p.visualStateVersion
        p.onPointerUp(3L)
        assertEquals(128, p.triggerValue(0))
        assertTrue(p.isTriggerLocked(0))
        assertTrue("Expected visualStateVersion increment on lock flip", p.visualStateVersion > verBeforeUp)

        // Tapping inside the start deadzone (x=110 => rawProg=0.05 <= deadzone=0.10) clears existing lock immediately
        val verBeforeDzTap = p.visualStateVersion
        assertTrue(p.onPointerDown(4L, 110f, 50f))
        assertFalse(p.isTriggerLocked(0))
        assertEquals(0, p.leftTrigger)
        assertEquals(0, p.triggerValue(0))
        assertTrue(p.visualStateVersion > verBeforeDzTap)
        p.onPointerUp(4L)
        assertFalse(p.isTriggerLocked(0))
        assertEquals(0, p.triggerValue(0))
    }

    @Test
    fun padOnlyToggleClearsOnResetAllWithoutSpuriousPcRelease() {
        val acc = PcInputAccumulator()
        val widgets = arrayOf<InputWidget>(
            ButtonWidget(
                id = 1,
                zOrder = 0,
                hitShape = RectZone(0f, 0f, 100f, 100f),
                buttonMask = PadButtons.A,
                isToggle = true,
            ),
        )
        val p = MultiTouchProcessor(widgets, pcInputSink = acc)

        assertTrue(p.onPointerDown(1L, 50f, 50f))
        assertFalse(p.onPointerUp(1L))
        assertEquals(PadButtons.A, p.buttons)
        assertTrue(p.isWidgetPressed(0))

        assertTrue(p.resetAll())
        assertEquals(PadButtons.NONE, p.buttons)
        assertFalse(p.isWidgetPressed(0))
        assertFalse(acc.consumePendingReleaseAll())
    }

    @Test
    fun stickSampleIsZeroAllocAndReturnsExpectedValues() {
        val widgets = arrayOf<InputWidget>(
            StickWidget(
                id = 1,
                zOrder = 0,
                target = StickTarget.LEFT,
                spec = StickSpec(200f, 500f, 80f, originMode = StickOriginMode.FIXED, travelRadius = 80f, deadzone = 0.1f),
            ),
        )
        val p = MultiTouchProcessor(widgets)
        p.onPointerDown(1L, 280f, 500f)
        val engaged = p.stickSample(StickTarget.LEFT)!!
        assertTrue(engaged.engaged)
        assertEquals(32767.toShort(), engaged.x)
        assertEquals(0.toShort(), engaged.y)

        var toggle = false
        val bytes = AllocationProbe.minAllocatedBytes {
            toggle = !toggle
            p.onPointerMove(1L, if (toggle) 260f else 240f, 500f)
            val s = p.stickSample(StickTarget.LEFT)
            if (s == null || !s.engaged) error("unreachable")
        }
        assertEquals("Expected 0-alloc stickSample()", 0L, bytes)
    }
}
