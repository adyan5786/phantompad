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

    @Test
    fun stickRadialOuterDeadzoneAndAxialDeadzoneBehaviorAndSymmetry() {
        val travel = 100f
        val dz = 0.20f

        // RADIAL + outerDeadzone=0.20 saturates at 80% travel radius
        val sat = StickMath.computePackedFromDelta(80f, 0f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.RADIAL, outerDeadzone = 0.20f)
        assertEquals(32767.toShort(), StickMath.unpackX(sat))
        assertEquals(0.toShort(), StickMath.unpackY(sat))
        // Midpoint between 20 and 80 is 50 -> 0.5 -> ~16384
        val mid = StickMath.computePackedFromDelta(50f, 0f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.RADIAL, outerDeadzone = 0.20f)
        assertEquals(16384.toShort(), StickMath.unpackX(mid))

        // AXIAL snaps X to 0 when |dx/r| <= dz even when |dy/r| is large
        val axialVert = StickMath.computePackedFromDelta(15f, -90f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.AXIAL)
        assertEquals(0.toShort(), StickMath.unpackX(axialVert))
        assertTrue(StickMath.unpackY(axialVert) > 25000)

        // Contrast with RADIAL at the same point (15, -90): X is non-zero
        val radialVert = StickMath.computePackedFromDelta(15f, -90f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.RADIAL)
        assertTrue(StickMath.unpackX(radialVert) > 0)

        // AXIAL + outerDeadzone diagonal clamps to unit circle
        val axialDiag = StickMath.computePackedFromDelta(85f, -85f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.AXIAL, outerDeadzone = 0.20f)
        val ax = StickMath.unpackX(axialDiag).toDouble()
        val ay = StickMath.unpackY(axialDiag).toDouble()
        assertEquals(ax, ay, 1.0)
        assertEquals(32767.0, hypot(ax, ay), 2.0)

        // AXIAL symmetry check
        val pNeg = StickMath.computePackedFromDelta(-45f, 30f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.AXIAL, outerDeadzone = 0.15f)
        val pPos = StickMath.computePackedFromDelta(45f, -30f, travel, dz, ResponseCurve.LINEAR, StickDeadzoneShape.AXIAL, outerDeadzone = 0.15f)
        assertEquals(-StickMath.unpackX(pPos).toInt(), StickMath.unpackX(pNeg).toInt())
        assertEquals(-StickMath.unpackY(pPos).toInt(), StickMath.unpackY(pNeg).toInt())

        // Zero-allocation check for AXIAL + outerDeadzone
        var toggle = false
        val allocBytes = io.github.adyan5786.phantompad.core.AllocationProbe.minAllocatedBytes {
            toggle = !toggle
            StickMath.computePackedFromDelta(
                if (toggle) 55f else -42f,
                if (toggle) -33f else 61f,
                travel,
                dz,
                ResponseCurve.LINEAR,
                StickDeadzoneShape.AXIAL,
                outerDeadzone = 0.15f,
            )
        }
        assertEquals("Expected 0-alloc axial stick math", 0L, allocBytes)
    }

    @Test
    fun triggerHairTriggerThresholdScalesSliderAndLeavesButtonUnchanged() {
        val zone = RectZone(0f, 0f, 100f, 200f)
        val slider = TriggerSpec(
            target = TriggerTarget.RIGHT,
            mode = TriggerMode.SLIDER,
            axis = SliderAxis.VERTICAL_DOWN,
            deadzone = 0.10f,
            hairTriggerThreshold = 0.50f,
        )
        assertEquals(0, TriggerMath.compute(slider, 50f, 20f, zone, pressed = true))   // 0.10 == dz -> 0
        assertEquals(128, TriggerMath.compute(slider, 50f, 60f, zone, pressed = true)) // 0.30 midpoint -> 128
        assertEquals(255, TriggerMath.compute(slider, 50f, 100f, zone, pressed = true)) // 0.50 == threshold -> 255
        assertEquals(255, TriggerMath.compute(slider, 50f, 180f, zone, pressed = true)) // 0.90 >= threshold -> 255

        // Default threshold 1.0 matches baseline
        assertEquals(128, TriggerMath.computeSlider(50f, 110f, zone, SliderAxis.VERTICAL_DOWN, deadzone = 0.10f, hairTriggerThreshold = 1.0f))

        // BUTTON mode still returns 255 immediately
        val btn = TriggerSpec(TriggerTarget.LEFT, TriggerMode.BUTTON, deadzone = 0.2f, hairTriggerThreshold = 0.5f)
        assertEquals(255, TriggerMath.compute(btn, 50f, 5f, zone, pressed = true))
    }

    @Test
    fun outerDeadzoneEndToEndFromLayoutDocumentThroughCodecTransformAndProcessor() {
        val codec = io.github.adyan5786.phantompad.core.layout.LayoutCodec()
        val bounds = RectZone(0f, 0f, 1000f, 1000f)

        for (shape in listOf(StickDeadzoneShape.RADIAL, StickDeadzoneShape.AXIAL)) {
            val doc = io.github.adyan5786.phantompad.core.layout.LayoutDocument(
                id = "outer_dz_${shape.name.lowercase()}",
                name = "Outer DZ Test",
                widgets = listOf(
                    io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                        id = "left_stick",
                        type = io.github.adyan5786.phantompad.core.layout.WidgetType.STICK,
                        x = 0.20f,
                        y = 0.20f,
                        w = 0.20f,
                        h = 0.20f,
                        label = "L",
                        stickOptions = io.github.adyan5786.phantompad.core.layout.StickOptions(
                            target = StickTarget.LEFT,
                            originMode = StickOriginMode.FIXED,
                            travelRadius = 0.10f, // 100 px on 1000x1000
                            deadzone = 0.10f,
                            deadzoneShape = shape,
                            outerDeadzone = 0.30f,
                        ),
                    ),
                ),
            )
            val encoded = codec.encode(doc)
            assertTrue(encoded is io.github.adyan5786.phantompad.core.layout.LayoutEncodeResult.Success)
            val decoded = codec.decode((encoded as io.github.adyan5786.phantompad.core.layout.LayoutEncodeResult.Success).json)
            assertTrue(decoded is io.github.adyan5786.phantompad.core.layout.LayoutDecodeResult.Success)
            val built = io.github.adyan5786.phantompad.core.layout.LayoutTransform.buildFromDocument(
                doc = (decoded as io.github.adyan5786.phantompad.core.layout.LayoutDecodeResult.Success).document,
                safeBounds = bounds,
            )
            val stick = built.widgets.single() as StickWidget
            assertEquals(0.30f, stick.spec.outerDeadzone, 1e-6f)
            assertEquals(shape, stick.spec.deadzoneShape)

            val p = MultiTouchProcessor(built.widgets)
            val cx = stick.spec.baseCx
            val cy = stick.spec.baseCy
            val travel = stick.spec.travelRadius

            // At 70% travel (= 1 - 0.30), output saturates to +32767 / -32767
            p.onPointerDown(1L, cx + travel * 0.70f, cy)
            assertEquals("$shape +X at 70%", 32767.toShort(), p.snapshotPadState().leftX)
            p.onPointerMove(1L, cx - travel * 0.70f, cy)
            assertEquals("$shape -X at 70%", (-32767).toShort(), p.snapshotPadState().leftX)
            p.onPointerMove(1L, cx, cy - travel * 0.70f)
            assertEquals("$shape +Y at 70%", 32767.toShort(), p.snapshotPadState().leftY)
            p.onPointerMove(1L, cx, cy + travel * 0.70f)
            assertEquals("$shape -Y at 70%", (-32767).toShort(), p.snapshotPadState().leftY)
            p.onPointerUp(1L)
        }

        // outerDeadzone = 0.0f remains bit-identical to baseline formula
        val baselineDoc = io.github.adyan5786.phantompad.core.layout.LayoutDocument(
            id = "outer_dz_zero",
            name = "Outer DZ Zero",
            widgets = listOf(
                io.github.adyan5786.phantompad.core.layout.LayoutWidget(
                    id = "left_stick",
                    type = io.github.adyan5786.phantompad.core.layout.WidgetType.STICK,
                    x = 0.20f,
                    y = 0.20f,
                    w = 0.20f,
                    h = 0.20f,
                    label = "L",
                    stickOptions = io.github.adyan5786.phantompad.core.layout.StickOptions(
                        target = StickTarget.LEFT,
                        originMode = StickOriginMode.FIXED,
                        travelRadius = 0.10f,
                        deadzone = 0.10f,
                        deadzoneShape = StickDeadzoneShape.RADIAL,
                        outerDeadzone = 0.0f,
                    ),
                ),
            ),
        )
        val builtZero = io.github.adyan5786.phantompad.core.layout.LayoutTransform.buildFromDocument(baselineDoc, bounds)
        val stickZero = builtZero.widgets.single() as StickWidget
        val pZero = MultiTouchProcessor(builtZero.widgets)
        pZero.onPointerDown(1L, stickZero.spec.baseCx + 70f, stickZero.spec.baseCy)
        val expected = StickMath.unpackX(StickMath.computePackedFromDelta(70f, 0f, 100f, 0.10f))
        assertEquals(expected, pZero.snapshotPadState().leftX)
        assertTrue("70% with 0 outerDz must not saturate", expected < 32767)
    }
}
