package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.AllocationProbe
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.PadState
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
}
