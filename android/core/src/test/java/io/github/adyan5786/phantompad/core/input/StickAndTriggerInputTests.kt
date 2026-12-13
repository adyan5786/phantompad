package io.github.adyan5786.phantompad.core.input

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickAndTriggerInputTests {

    @Test
    fun stickOriginModesRelativeFixedFloating() {
        val baseCx = 200f
        val baseCy = 300f
        val baseR = 80f
        val zone = RectZone(50f, 150f, 350f, 450f)

        // Touch down inside zone, outside visual base circle
        val downX = 100f
        val downY = 200f
        val dragRightX = 180f // +80 from downX, -20 from baseCx

        // RELATIVE: origin is down point, visual base stays at baseCx/baseCy
        val relSpec = StickSpec(baseCx, baseCy, baseR, touchZone = zone, originMode = StickOriginMode.RELATIVE, travelRadius = 80f, deadzone = 0.1f)
        val relSample = StickMath.computeSample(relSpec, downX, downY, dragRightX, downY, engaged = true)
        assertEquals(32767.toShort(), relSample.x)
        assertEquals(0.toShort(), relSample.y)
        assertEquals(baseCx, relSample.visualBaseCx, 0f)
        assertEquals(baseCy, relSample.visualBaseCy, 0f)
        assertTrue(relSample.engaged)

        // FIXED: origin is baseCx/baseCy regardless of down point
        val fixedSpec = relSpec.copy(originMode = StickOriginMode.FIXED)
        val fixedSample = StickMath.computeSample(fixedSpec, downX, downY, baseCx + 80f, baseCy, engaged = true)
        assertEquals(32767.toShort(), fixedSample.x)
        assertEquals(0.toShort(), fixedSample.y)
        assertEquals(baseCx, fixedSample.visualBaseCx, 0f)
        assertEquals(baseCy, fixedSample.visualBaseCy, 0f)

        // FLOATING: origin is down point AND visual base jumps to down point while engaged
        val floatSpec = relSpec.copy(originMode = StickOriginMode.FLOATING)
        val floatSample = StickMath.computeSample(floatSpec, downX, downY, dragRightX, downY, engaged = true)
        assertEquals(32767.toShort(), floatSample.x)
        assertEquals(0.toShort(), floatSample.y)
        assertEquals(downX, floatSample.visualBaseCx, 0f)
        assertEquals(downY, floatSample.visualBaseCy, 0f)

        // Released floating stick returns visual base to home
        val released = StickMath.computeSample(floatSpec, downX, downY, dragRightX, downY, engaged = false)
        assertEquals(0.toShort(), released.x)
        assertEquals(0.toShort(), released.y)
        assertEquals(baseCx, released.visualBaseCx, 0f)
        assertEquals(baseCy, released.visualBaseCy, 0f)
        assertFalse(released.engaged)
    }

    @Test
    fun stickDeadzoneEdgesRescaleAndOuterClamp() {
        val travel = 100f
        val dz = 0.20f

        // Inside and exact deadzone boundary -> 0
        for (r in listOf(0f, 10f, 19.9f, 20f)) {
            val packed = StickMath.computePackedFromDelta(r, 0f, travel, dz)
            assertEquals(0.toShort(), StickMath.unpackX(packed))
            assertEquals(0.toShort(), StickMath.unpackY(packed))
        }

        // Just outside deadzone starts near 0 (rescaled, no jump)
        val justOut = StickMath.computePackedFromDelta(20.5f, 0f, travel, dz)
        val justOutX = StickMath.unpackX(justOut).toInt()
        assertTrue("Expected small positive start near 0, got $justOutX", justOutX in 100..300)

        // Midpoint (60 / 100 -> (0.6 - 0.2)/0.8 = 0.5 -> ~16384)
        val mid = StickMath.computePackedFromDelta(60f, 0f, travel, dz)
        assertEquals(16384.toShort(), StickMath.unpackX(mid))

        // Outer circular clamp beyond travelRadius (diagonal 200, -200)
        val diag = StickMath.computePackedFromDelta(200f, -200f, travel, dz)
        val dx = StickMath.unpackX(diag).toDouble()
        val dy = StickMath.unpackY(diag).toDouble()
        assertEquals(dx, dy, 1.0)
        assertEquals(32767.0, hypot(dx, dy), 2.0)
    }

    @Test
    fun responseCurveLinearAndExpoWithParameter() {
        val linear = ResponseCurve(ResponseCurveType.LINEAR, 1f)
        val expo2 = ResponseCurve(ResponseCurveType.EXPO, 2f)
        val expoHalf = ResponseCurve(ResponseCurveType.EXPO, 0.5f)

        assertEquals(0f, expo2.evaluate(-0.5f), 0f)
        assertEquals(1f, expo2.evaluate(1.5f), 0f)
        assertEquals(0.5f, linear.evaluate(0.5f), 1e-6f)
        assertEquals(0.25f, expo2.evaluate(0.5f), 1e-6f)
        assertEquals(0.70710677f, expoHalf.evaluate(0.5f), 1e-5f)

        // Expo param > 1 reduces mid-stick sensitivity compared to linear
        val linPacked = StickMath.computePackedFromDelta(60f, 0f, 100f, 0.2f, linear)
        val expPacked = StickMath.computePackedFromDelta(60f, 0f, 100f, 0.2f, expo2)
        assertEquals(16384.toShort(), StickMath.unpackX(linPacked))
        assertEquals(8192.toShort(), StickMath.unpackX(expPacked))
    }

    @Test
    fun propertyMonotonicitySymmetryAndClampAcrossRandomInputs() {
        val rng = Random(20261213)
        val curves = listOf(
            ResponseCurve(ResponseCurveType.LINEAR, 1f),
            ResponseCurve(ResponseCurveType.EXPO, 1.8f),
            ResponseCurve(ResponseCurveType.EXPO, 0.6f),
        )

        repeat(200) {
            val travel = rng.nextFloat() * 180f + 20f
            val dz = rng.nextFloat() * 0.4f
            val curve = curves[rng.nextInt(curves.size)]
            val angle = rng.nextDouble(0.0, 2.0 * PI)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()

            var prevMag = -1.0
            for (step in 0..40) {
                val r = (step / 25f) * travel // sweeps 0 .. 1.6 * travel
                val dx = r * cosA
                val dy = r * sinA
                val p = StickMath.computePackedFromDelta(dx, dy, travel, dz, curve)
                val x = StickMath.unpackX(p).toInt()
                val y = StickMath.unpackY(p).toInt()
                val outMag = hypot(x.toDouble(), y.toDouble())

                // Outer clamp property
                assertTrue("Magnitude exceeded 32768: $outMag", outMag <= 32768.0)
                // Monotonic non-decreasing output magnitude along any ray
                assertTrue("Non-monotonic at step=$step: $outMag < $prevMag", outMag + 1.5 >= prevMag)
                prevMag = outMag

                // Odd/negation symmetry: f(-dx, -dy) == (-x, -y)
                val pNeg = StickMath.computePackedFromDelta(-dx, -dy, travel, dz, curve)
                assertEquals(-x, StickMath.unpackX(pNeg).toInt())
                assertEquals(-y, StickMath.unpackY(pNeg).toInt())

                // Axis mirror symmetry: f(-dx, dy) == (-x, y)
                val pMirrorX = StickMath.computePackedFromDelta(-dx, dy, travel, dz, curve)
                assertEquals(-x, StickMath.unpackX(pMirrorX).toInt())
                assertEquals(y, StickMath.unpackY(pMirrorX).toInt())

                // Diagonal swap symmetry: f(-dy, -dx) swaps X and Y
                val pSwap = StickMath.computePackedFromDelta(-dy, -dx, travel, dz, curve)
                assertEquals(y, StickMath.unpackX(pSwap).toInt())
                assertEquals(x, StickMath.unpackY(pSwap).toInt())
            }
        }
    }

    @Test
    fun triggerButtonAndSliderModesWithDeadzoneAndClamp() {
        val zone = RectZone(100f, 100f, 200f, 300f) // height 200, width 100
        val btnSpec = TriggerSpec(TriggerTarget.LEFT, TriggerMode.BUTTON)
        assertEquals(0, TriggerMath.compute(btnSpec, 150f, 150f, zone, pressed = false))
        assertEquals(255, TriggerMath.compute(btnSpec, 150f, 150f, zone, pressed = true))

        val sliderDown = TriggerSpec(TriggerTarget.RIGHT, TriggerMode.SLIDER, SliderAxis.VERTICAL_DOWN, deadzone = 0.2f)
        assertEquals(0, TriggerMath.compute(sliderDown, 150f, 50f, zone, pressed = true))   // above top -> 0
        assertEquals(0, TriggerMath.compute(sliderDown, 150f, 140f, zone, pressed = true))  // 20% = deadzone -> 0
        assertEquals(128, TriggerMath.compute(sliderDown, 150f, 220f, zone, pressed = true)) // 60% -> (0.6-0.2)/0.8 = 0.5 -> 128
        assertEquals(255, TriggerMath.compute(sliderDown, 150f, 350f, zone, pressed = true)) // below bottom -> 255

        // Monotonicity for all 4 slider axes
        for (axis in SliderAxis.entries) {
            var prev = -1
            for (i in 0..20) {
                val frac = i / 20f
                val x = zone.left + frac * zone.width
                val y = zone.top + frac * zone.height
                val v = when (axis) {
                    SliderAxis.VERTICAL_DOWN, SliderAxis.HORIZONTAL_RIGHT ->
                        TriggerMath.computeSlider(x, y, zone, axis, deadzone = 0.1f)
                    SliderAxis.VERTICAL_UP ->
                        TriggerMath.computeSlider(x, zone.bottom - frac * zone.height, zone, axis, deadzone = 0.1f)
                    SliderAxis.HORIZONTAL_LEFT ->
                        TriggerMath.computeSlider(zone.right - frac * zone.width, y, zone, axis, deadzone = 0.1f)
                }
                assertTrue(v in 0..255)
                assertTrue("Slider not monotonic for $axis: $v < $prev", v >= prev)
                prev = v
            }
            assertEquals(255, prev)
        }
    }

    @Test
    fun nanAndDegenerateInputsNeverThrow() {
        val badZone = RectZone(10f, 10f, 5f, 5f)
        assertEquals(0f, badZone.area, 0f)
        assertFalse(badZone.contains(Float.NaN, 10f))
        assertEquals(0L, StickMath.computePackedFromDelta(Float.NaN, 10f, 100f))
        assertEquals(0L, StickMath.computePackedFromDelta(10f, 10f, -5f))
        assertEquals(0, TriggerMath.computeSlider(Float.POSITIVE_INFINITY, 10f, badZone, SliderAxis.VERTICAL_DOWN))
        assertEquals(0f, abs(ResponseCurve(ResponseCurveType.EXPO, Float.NaN).evaluate(0f)), 0f)
    }
}
