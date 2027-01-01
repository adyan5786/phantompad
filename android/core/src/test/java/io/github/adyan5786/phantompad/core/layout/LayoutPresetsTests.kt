package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.CircleZone
import io.github.adyan5786.phantompad.core.input.ControllerWidgetLayout
import io.github.adyan5786.phantompad.core.input.HitShape
import io.github.adyan5786.phantompad.core.input.RectZone
import io.github.adyan5786.phantompad.core.input.StickWidget
import io.github.adyan5786.phantompad.core.input.TriggerMode
import io.github.adyan5786.phantompad.core.input.WidgetVisualKind
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class LayoutPresetsTests {
    private val codec = LayoutCodec()
    private val aspectRatios = listOf(
        Triple("16:9", 1600f, 900f),
        Triple("19.5:9", 1950f, 900f),
        Triple("20:9", 2000f, 900f),
        Triple("21:9", 2100f, 900f),
    )
    private val portraitAspectRatios = listOf(
        Triple("9:16", 900f, 1600f),
        Triple("9:19.5", 900f, 1950f),
        Triple("9:20", 900f, 2000f),
        Triple("9:21", 900f, 2100f),
    )

    @Test
    fun loadsAndValidatesEveryBuiltInPreset() {
        val expectedOrder = listOf(
            LayoutPresets.XBOX_ID,
            LayoutPresets.DUALSENSE_ID,
            LayoutPresets.SWITCH_ID,
            LayoutPresets.GAMECUBE_ID,
            LayoutPresets.MEDIA_MOUSE_ID,
            LayoutPresets.FPS_ID,
            LayoutPresets.RACING_ID,
            LayoutPresets.MINIMAL_ID,
        )
        assertEquals(8, LayoutPresets.PRESET_IDS.size)
        assertEquals(LayoutPresets.XBOX_ID, LayoutPresets.DEFAULT_ID)
        assertEquals(LayoutPresets.XBOX_ID, BuiltinLayouts.DEFAULT_ID)
        assertEquals(LayoutPresets.XBOX_ID, BuiltinLayouts.byId("nonexistent_layout").id)
        assertEquals(expectedOrder, LayoutPresets.PRESET_IDS)
        assertEquals(expectedOrder, BuiltinLayouts.ALL.map { it.id })
        assertEquals(8, BuiltinLayouts.ALL.size)
        assertTrue(LayoutPresets.isReadOnly(LayoutPresets.GAMECUBE_ID))
        assertTrue(LayoutPresets.isReadOnly(LayoutPresets.MEDIA_MOUSE_ID))

        for (id in LayoutPresets.PRESET_IDS) {
            assertTrue("Preset '$id' should be read-only", LayoutPresets.isReadOnly(id))
            val raw = LayoutPresets.loadJson(id)
            assertNotNull("Missing JSON asset for preset '$id'", raw)

            val decoded = codec.decode(raw!!)
            assertTrue(
                "Preset '$id' failed decode/validation: $decoded",
                decoded is LayoutDecodeResult.Success,
            )
            val doc = (decoded as LayoutDecodeResult.Success).document
            assertEquals(id, doc.id)
            assertTrue("Preset '$id' should have widgets", doc.widgets.isNotEmpty())
            val validation = LayoutValidator.validate(doc)
            assertTrue("Preset '$id' validation errors: ${validation.errors}", validation.isValid)
            assertTrue("Preset '$id' must leave hardwareBindings unbound", doc.hardwareBindings.isEmpty())
        }
    }

    @Test
    fun allPresetsRespectSafeEdgeMarginsAndPositiveGapsAcrossAspectRatios() {
        for (doc in LayoutPresets.ALL) {
            val isPortrait = doc.orientation == LayoutOrientation.PORTRAIT
            val ratios = if (isPortrait) portraitAspectRatios else aspectRatios
            for ((arName, width, height) in ratios) {
                val bounds = RectZone(0f, 0f, width, height)
                val built = ControllerWidgetLayout.fromDocument(doc, bounds)
                val exitZone = if (isPortrait) {
                    RectZone(0.35f * width, 0.925f * height, 0.65f * width, height)
                } else {
                    RectZone(0.43f * width, 0.84f * height, 0.57f * width, height)
                }
                val minDim = min(width, height)
                val minGapPx = 0.008f * minDim

                var minLeftNorm = 1f
                var maxRightNorm = 0f
                var minTopNorm = 1f
                var maxBottomNorm = 0f

                for (i in built.visuals.indices) {
                    val vi = built.visuals[i]
                    val (l, t, r, b) = renderedBounds(vi.shape)
                    val nl = l / width
                    val nt = t / height
                    val nr = r / width
                    val nb = b / height
                    minLeftNorm = min(minLeftNorm, nl)
                    maxRightNorm = max(maxRightNorm, nr)
                    minTopNorm = min(minTopNorm, nt)
                    maxBottomNorm = max(maxBottomNorm, nb)

                    assertTrue(
                        "${doc.id} ($arName) '${doc.widgets[i].id}' left=$nl < 0.01",
                        nl >= 0.01f,
                    )
                    assertTrue(
                        "${doc.id} ($arName) '${doc.widgets[i].id}' right=$nr > 0.99",
                        nr <= 0.99f,
                    )
                    assertTrue(
                        "${doc.id} ($arName) '${doc.widgets[i].id}' top=$nt < 0.01",
                        nt >= 0.01f,
                    )
                    assertTrue(
                        "${doc.id} ($arName) '${doc.widgets[i].id}' bottom=$nb > 0.99",
                        nb <= 0.99f,
                    )

                    val exitVisGap = shapeGapPx(vi.shape, exitZone)
                    assertTrue(
                        "${doc.id} ($arName) '${doc.widgets[i].id}' visual gap to Exit=$exitVisGap <= $minGapPx",
                        exitVisGap > minGapPx,
                    )
                }

                assertTrue(
                    "${doc.id} ($arName) topmost widget top=$minTopNorm should be <= 0.05",
                    minTopNorm <= 0.05f,
                )
                assertTrue(
                    "${doc.id} ($arName) minLeft=$minLeftNorm should be close to left edge (<= 0.05)",
                    minLeftNorm <= 0.05f,
                )
                assertTrue(
                    "${doc.id} ($arName) maxRight=$maxRightNorm should be close to right edge (>= 0.95)",
                    maxRightNorm >= 0.95f,
                )
                assertTrue(
                    "${doc.id} ($arName) maxBottom=$maxBottomNorm should use bottom area",
                    maxBottomNorm >= if (isPortrait) 0.88f else 0.92f,
                )

                // Pairwise visual gap for ALL widgets (including STICK vs non-STICK)
                for (i in built.visuals.indices) {
                    val vi = built.visuals[i]
                    for (j in i + 1 until built.visuals.size) {
                        val vj = built.visuals[j]
                        val gap = shapeGapPx(vi.shape, vj.shape)
                        assertTrue(
                            "${doc.id} ($arName) visual gap '${doc.widgets[i].id}' vs '${doc.widgets[j].id}' = ${gap / minDim} <= 0.008",
                            gap > minGapPx,
                        )
                    }
                }

                // Pairwise and Exit hitbox gap for all non-STICK widgets
                val nonStickIndices = built.widgets.indices.filter { built.widgets[it] !is StickWidget }
                for (i in nonStickIndices) {
                    val wi = built.widgets[i]
                    val exitHitGap = shapeGapPx(wi.hitShape, exitZone)
                    assertTrue(
                        "${doc.id} ($arName) '${doc.widgets[i].id}' hitbox gap to Exit=${exitHitGap / minDim} <= 0.008",
                        exitHitGap > minGapPx,
                    )
                }
                for (a in nonStickIndices.indices) {
                    val i = nonStickIndices[a]
                    for (b in a + 1 until nonStickIndices.size) {
                        val j = nonStickIndices[b]
                        val gap = shapeGapPx(built.widgets[i].hitShape, built.widgets[j].hitShape)
                        assertTrue(
                            "${doc.id} ($arName) hitbox gap '${doc.widgets[i].id}' vs '${doc.widgets[j].id}' = ${gap / minDim} <= 0.008",
                            gap > minGapPx,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun switchPresetIsAsymmetricSwitchProWithProportionalDpad() {
        val doc = LayoutPresets.SWITCH
        val byId = doc.widgets.associateBy { it.id }

        assertEquals(MotionOutput.DSU, doc.motion.motionOutput)
        assertEquals(GyroMode.TOGGLE, doc.motion.gyroMode)

        // Mirrored top shoulder/trigger row, -/+, and LS/RS
        for ((leftId, rightId) in listOf("lt" to "rt", "lb" to "rb", "back" to "start", "ls_click" to "rs_click")) {
            val l = byId[leftId]!!
            val r = byId[rightId]!!
            assertEquals("$leftId/$rightId y", l.y, r.y, 0.001f)
            assertEquals("$leftId/$rightId w", l.w, r.w, 0.001f)
            assertEquals("$leftId/$rightId h", l.h, r.h, 0.001f)
            assertEquals("$leftId/$rightId mirror cx", 1.0f, (l.x + l.w * 0.5f) + (r.x + r.w * 0.5f), 0.001f)
        }

        // Asymmetric Switch Pro placement
        val ls = byId["left_stick"]!!
        val dpad = byId["dpad"]!!
        val rs = byId["right_stick"]!!
        assertTrue("Switch left stick should be above D-pad", ls.y < dpad.y)
        assertTrue("Switch left stick should be left of D-pad", ls.x < dpad.x)
        assertTrue("Switch right stick should be below X face button", rs.y > byId["x"]!!.y)

        // Minus strictly left of Plus
        assertTrue(byId["back"]!!.x + byId["back"]!!.w < byId["start"]!!.x)
        assertEquals("-", byId["back"]!!.label)
        assertEquals("+", byId["start"]!!.label)

        // LS strictly left of RS, and HOME (GUIDE) centered above Exit
        assertEquals("LS", byId["ls_click"]!!.label)
        assertEquals("RS", byId["rs_click"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.L_STICK), byId["ls_click"]!!.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.R_STICK), byId["rs_click"]!!.action)
        assertTrue(byId["ls_click"]!!.x + byId["ls_click"]!!.w < byId["rs_click"]!!.x)
        assertEquals("HOME", byId["guide"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.GUIDE), byId["guide"]!!.action)
        assertEquals(0.5f, byId["guide"]!!.x + byId["guide"]!!.w * 0.5f, 0.001f)

        // Centered gyro & recenter
        assertEquals(0.5f, byId["gyro"]!!.x + byId["gyro"]!!.w * 0.5f, 0.001f)
        assertEquals(LayoutAction.MotionSwitch, byId["gyro"]!!.action)
        assertEquals(listOf(GyroMode.TOGGLE, GyroMode.HOLD), byId["gyro"]!!.visibleWhen?.gyroModes)
        assertEquals(0.5f, byId["recenter"]!!.x + byId["recenter"]!!.w * 0.5f, 0.001f)
        assertEquals(MotionOutput.STICK, byId["recenter"]!!.visibleWhen?.motionOutput)
        assertEquals(true, byId["recenter"]!!.visibleWhen?.motionActive)

        // DPAD size ratio vs ABXY cluster span is 0.85..1.15
        assertEquals(WidgetType.DPAD, dpad.type)
        val faceIds = listOf("a", "b", "x", "y")
        val faceMinY = faceIds.minOf { byId[it]!!.y }
        val faceMaxY = faceIds.maxOf { byId[it]!!.y + byId[it]!!.h }
        val ratio = dpad.h / (faceMaxY - faceMinY)
        assertTrue("switch dpad/face ratio=$ratio out of [0.85, 1.15]", ratio in 0.85f..1.15f)

        // Switch positional mapping to Xbox actions (X top, Y left, A right, B bottom)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.B), byId["b"]!!.action)
        assertEquals("A", byId["b"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.A), byId["a"]!!.action)
        assertEquals("B", byId["a"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.Y), byId["y"]!!.action)
        assertEquals("X", byId["y"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.X), byId["x"]!!.action)
        assertEquals("Y", byId["x"]!!.label)
        assertTrue(byId["y"]!!.y < byId["a"]!!.y)
        assertTrue(byId["x"]!!.x < byId["b"]!!.x)

        // Stick touch zones are created on build
        val built = ControllerWidgetLayout.fromDocument(doc, RectZone(0f, 0f, 1600f, 900f))
        assertEquals(2, built.widgets.filterIsInstance<StickWidget>().size)
    }

    @Test
    fun xboxPresetHasAsymmetricLayoutGuideAndProportionalDpad() {
        val doc = LayoutPresets.XBOX
        val byId = doc.widgets.associateBy { it.id }
        assertEquals(GyroMode.OFF, doc.motion.gyroMode)
        assertEquals(false, doc.motion.tiltEnabled)

        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.BACK), byId["back"]!!.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.GUIDE), byId["guide"]!!.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.START), byId["start"]!!.action)
        assertTrue(byId["back"]!!.x + byId["back"]!!.w < byId["guide"]!!.x)
        assertTrue(byId["guide"]!!.x + byId["guide"]!!.w < byId["start"]!!.x)
        assertEquals("LS", byId["ls_click"]!!.label)
        assertEquals("RS", byId["rs_click"]!!.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.L_STICK), byId["ls_click"]!!.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.R_STICK), byId["rs_click"]!!.action)
        assertTrue(byId["ls_click"]!!.x + byId["ls_click"]!!.w < byId["rs_click"]!!.x)

        // Side-by-side top shoulder row: LT < LB < GYRO < RB < RT
        assertEquals(byId["lt"]!!.y, byId["lb"]!!.y, 0.001f)
        assertEquals(byId["rb"]!!.y, byId["rt"]!!.y, 0.001f)
        assertEquals(byId["lt"]!!.y, byId["rt"]!!.y, 0.001f)
        assertTrue(byId["lt"]!!.x + byId["lt"]!!.w < byId["lb"]!!.x)
        assertTrue(byId["lb"]!!.x + byId["lb"]!!.w < byId["gyro"]!!.x)
        assertTrue(byId["gyro"]!!.x + byId["gyro"]!!.w < byId["rb"]!!.x)
        assertTrue(byId["rb"]!!.x + byId["rb"]!!.w < byId["rt"]!!.x)
        assertTrue(byId["back"]!!.y > byId["lt"]!!.y + byId["lt"]!!.h)

        // Asymmetric Xbox layout: left stick upper-left, DPAD lower-left, ABXY upper-right, right stick lower-right
        val ls = byId["left_stick"]!!
        val dpad = byId["dpad"]!!
        val rs = byId["right_stick"]!!
        assertTrue(ls.y < dpad.y)
        assertTrue(ls.x < dpad.x)
        assertTrue(rs.y > byId["x"]!!.y)

        val faceIds = listOf("a", "b", "x", "y")
        val faceSpan = faceIds.maxOf { byId[it]!!.y + byId[it]!!.h } - faceIds.minOf { byId[it]!!.y }
        val ratio = dpad.h / faceSpan
        assertTrue("xbox dpad/face ratio=$ratio out of [0.85, 1.15]", ratio in 0.85f..1.15f)
    }

    @Test
    fun dualsenseGamecubeFpsRacingAndMinimalPresetsHaveExpectedFeatures() {
        val dsDoc = LayoutPresets.DUALSENSE
        assertEquals(MotionOutput.DSU, dsDoc.motion.motionOutput)
        assertEquals(GyroMode.ALWAYS, dsDoc.motion.gyroMode)
        val ds = dsDoc.widgets.associateBy { it.id }
        assertEquals("shape_cross", ds["cross"]?.iconId)
        assertEquals("shape_circle", ds["circle"]?.iconId)
        assertEquals("shape_square", ds["square"]?.iconId)
        assertEquals("magenta", ds["square"]?.colorToken)
        assertEquals("shape_triangle", ds["triangle"]?.iconId)
        assertEquals("L1", ds["l1"]?.label)
        assertEquals("R1", ds["r1"]?.label)
        assertEquals("L2", ds["l2"]?.label)
        assertEquals("R2", ds["r2"]?.label)
        // Side-by-side top shoulder row: L2 < L1 < GYRO < R1 < R2
        assertEquals(ds["l2"]!!.y, ds["l1"]!!.y, 0.001f)
        assertEquals(ds["r1"]!!.y, ds["r2"]!!.y, 0.001f)
        assertTrue(ds["l2"]!!.x + ds["l2"]!!.w < ds["l1"]!!.x)
        assertTrue(ds["l1"]!!.x + ds["l1"]!!.w < ds["gyro"]!!.x)
        assertTrue(ds["gyro"]!!.x + ds["gyro"]!!.w < ds["r1"]!!.x)
        assertTrue(ds["r1"]!!.x + ds["r1"]!!.w < ds["r2"]!!.x)
        assertTrue(ds["create"]!!.y > ds["l2"]!!.y + ds["l2"]!!.h)
        assertTrue(ds["options"]!!.y > ds["r2"]!!.y + ds["r2"]!!.h)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.BACK), ds["create"]?.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.START), ds["options"]?.action)
        assertTrue(ds["create"]!!.x + ds["create"]!!.w < ds["options"]!!.x)
        assertEquals("L3", ds["l3"]?.label)
        assertEquals("R3", ds["r3"]?.label)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.L_STICK), ds["l3"]?.action)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.R_STICK), ds["r3"]?.action)
        assertTrue(ds["l3"]!!.x + ds["l3"]!!.w < ds["r3"]!!.x)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.GUIDE), ds["guide"]?.action)
        assertEquals("HOME", ds["guide"]?.label)
        assertEquals(null, ds["guide"]?.iconId)
        assertEquals(listOf(GyroMode.TOGGLE, GyroMode.HOLD), ds["gyro"]?.visibleWhen?.gyroModes)
        val dsFaceIds = listOf("triangle", "square", "circle", "cross")
        val dsSpan = dsFaceIds.maxOf { ds[it]!!.y + ds[it]!!.h } - dsFaceIds.minOf { ds[it]!!.y }
        val dsRatio = ds["dpad"]!!.h / dsSpan
        assertTrue("dualsense dpad/face ratio=$dsRatio out of [0.85, 1.15]", dsRatio in 0.85f..1.15f)

        val gc = LayoutPresets.GAMECUBE.widgets.associateBy { it.id }
        assertNotNull(gc["l"])
        assertNotNull(gc["r"])
        assertNotNull(gc["z"])
        assertNotNull(gc["dpad"])
        assertNotNull(gc["start"])
        assertNotNull(gc["left_stick"])
        assertNotNull(gc["c_stick"])
        assertEquals("indigo", gc["z"]?.colorToken)
        assertEquals(LayoutAction.GamepadButton(GamepadButtonId.RB), gc["z"]?.action)
        assertTrue("GameCube Z should be on top row", gc["z"]!!.y <= 0.05f)
        assertTrue("GameCube Z should be strictly left of R", gc["z"]!!.x + gc["z"]!!.w < gc["r"]!!.x)
        assertEquals("abxy_a", gc["a"]?.colorToken)
        assertEquals("abxy_b", gc["b"]?.colorToken)
        assertTrue(gc["a"]!!.h > gc["b"]!!.h)
        assertEquals("abxy_y", gc["c_stick"]?.colorToken)
        assertEquals(gc["y"]!!.w, gc["y"]!!.h, 0.001f)
        assertEquals(gc["x"]!!.w, gc["x"]!!.h, 0.001f)
        assertEquals(gc["y"]!!.w, gc["x"]!!.w, 0.001f)
        assertEquals(gc["y"]!!.h, gc["x"]!!.h, 0.001f)

        val gcBuilt = ControllerWidgetLayout.fromDocument(LayoutPresets.GAMECUBE, RectZone(0f, 0f, 1600f, 900f))
        val gcA = gcBuilt.visuals.first { it.label == "A" }
        val gcB = gcBuilt.visuals.first { it.label == "B" }
        val gcY = gcBuilt.visuals.first { it.label == "Y" }
        val gcX = gcBuilt.visuals.first { it.label == "X" }
        val gcC = gcBuilt.visuals.first { it.label == "C" }
        assertEquals(WidgetVisualKind.BUTTON_ROUND, gcA.kind)
        assertEquals(WidgetVisualKind.BUTTON_ROUND, gcY.kind)
        assertEquals(WidgetVisualKind.BUTTON_ROUND, gcX.kind)
        assertEquals((gcY.shape as CircleZone).radius, (gcX.shape as CircleZone).radius, 0.001f)
        assertTrue("GameCube B should be clear of C-stick", shapeGapPx(gcB.shape, gcC.shape) > 0.008f * 900f)

        val fps = LayoutPresets.FPS
        assertEquals(GyroMode.HOLD, fps.motion.gyroMode)
        val fpsGyro = fps.widgets.firstOrNull { it.action == LayoutAction.MotionSwitch }
        assertNotNull(fpsGyro)
        assertEquals(ButtonInputMode.HOLD, fpsGyro!!.buttonOptions?.mode)
        val fpsById = fps.widgets.associateBy { it.id }
        assertEquals(fpsById["ads"]!!.y, fpsById["lb"]!!.y, 0.001f)
        assertEquals(fpsById["rb"]!!.y, fpsById["fire"]!!.y, 0.001f)
        assertTrue(fpsById["ads"]!!.x + fpsById["ads"]!!.w < fpsById["lb"]!!.x)
        assertTrue(fpsById["lb"]!!.x + fpsById["lb"]!!.w < fpsGyro.x)
        assertTrue(fpsGyro.x + fpsGyro.w < fpsById["rb"]!!.x)
        assertTrue(fpsById["rb"]!!.x + fpsById["rb"]!!.w < fpsById["fire"]!!.x)
        assertTrue(fpsById["back"]!!.y > fpsById["ads"]!!.y + fpsById["ads"]!!.h)

        val racing = LayoutPresets.RACING
        assertTrue(racing.motion.tiltEnabled)
        val triggers = racing.widgets.filter { it.type == WidgetType.TRIGGER }
        assertEquals(2, triggers.size)
        assertTrue(triggers.all { it.triggerOptions?.mode == TriggerMode.SLIDER })
        val racingRecenter = racing.widgets.firstOrNull { it.id == "recenter" }
        assertNotNull(racingRecenter)
        assertEquals("RECENTER", racingRecenter!!.label)
        assertEquals(MotionOutput.STICK, racingRecenter.visibleWhen?.motionOutput)
        assertEquals(true, racingRecenter.visibleWhen?.motionActive)
        val racingTilt = racing.widgets.firstOrNull { it.id == "tilt_switch" }
        assertNotNull(racingTilt)
        assertEquals("TILT", racingTilt!!.label)
        assertEquals(WidgetType.BUTTON, racingTilt.type)
        assertEquals(LayoutAction.TiltSwitch, racingTilt.action)
        assertEquals(ButtonInputMode.TOGGLE, racingTilt.buttonOptions?.mode)
        assertEquals(MotionOutput.STICK, racingTilt.visibleWhen?.motionOutput)
        assertEquals(true, racingTilt.visibleWhen?.tiltEnabled)

        val minimal = LayoutPresets.MINIMAL
        assertTrue(minimal.widgets.size < LayoutPresets.XBOX.widgets.size)

        val mediaMouse = LayoutPresets.MEDIA_MOUSE
        assertEquals(LayoutOrientation.PORTRAIT, mediaMouse.orientation)
        assertEquals(GyroMode.OFF, mediaMouse.motion.gyroMode)
        assertEquals(false, mediaMouse.motion.tiltEnabled)
        val mmById = mediaMouse.widgets.associateBy { it.id }
        assertEquals(WidgetType.TOUCHPAD, mmById["touchpad"]?.type)
        assertEquals(null, mmById["touchpad"]?.action)
        assertEquals("media_prev", mmById["media_prev"]?.iconId)
        assertEquals("media_play_pause", mmById["media_play_pause"]?.iconId)
        assertEquals("media_next", mmById["media_next"]?.iconId)
        assertEquals("vol_down", mmById["vol_down"]?.iconId)
        assertEquals("vol_mute", mmById["vol_mute"]?.iconId)
        assertEquals("vol_up", mmById["vol_up"]?.iconId)
        assertEquals(LayoutAction.MouseButton("LEFT"), mmById["mouse_left"]?.action)
        assertEquals(LayoutAction.MouseButton("RIGHT"), mmById["mouse_right"]?.action)
        assertEquals(LayoutAction.Key("MEDIA_PLAY_PAUSE"), mmById["media_play_pause"]?.action)
        assertEquals(LayoutAction.Key("MEDIA_NEXT"), mmById["media_next"]?.action)
        assertEquals(LayoutAction.Key("MEDIA_PREV"), mmById["media_prev"]?.action)
        assertEquals(LayoutAction.Key("VOLUME_UP"), mmById["vol_up"]?.action)
        assertEquals(LayoutAction.Key("VOLUME_DOWN"), mmById["vol_down"]?.action)
        assertEquals(LayoutAction.Key("VOLUME_MUTE"), mmById["vol_mute"]?.action)
        assertEquals(LayoutAction.Key("ESCAPE"), mmById["esc"]?.action)
        assertEquals(LayoutAction.Key("ENTER"), mmById["enter"]?.action)
        val mmLeft = mmById["mouse_left"]!!
        val mmRight = mmById["mouse_right"]!!
        val mmTp = mmById["touchpad"]!!
        assertEquals("media_mouse click row left edge aligns with touchpad", mmTp.x, mmLeft.x, 0.001f)
        assertEquals("media_mouse click row right edge aligns with touchpad", mmTp.x + mmTp.w, mmRight.x + mmRight.w, 0.001f)
        assertEquals("media_mouse L CLICK and R CLICK must be equal width", mmLeft.w, mmRight.w, 0.001f)
        assertEquals("media_mouse L CLICK and R CLICK must mirror around x=0.50", 1.0f, (mmLeft.x + mmLeft.w * 0.5f) + (mmRight.x + mmRight.w * 0.5f), 0.001f)
        val mmValidation = LayoutValidator.validate(mediaMouse)
        assertTrue("Media & Mouse should have no warnings: ${mmValidation.warnings}", mmValidation.warnings.isEmpty())
    }

    private fun renderedBounds(shape: HitShape): FloatArray = when (shape) {
        is RectZone -> floatArrayOf(shape.left, shape.top, shape.right, shape.bottom)
        is CircleZone -> floatArrayOf(
            shape.cx - shape.radius,
            shape.cy - shape.radius,
            shape.cx + shape.radius,
            shape.cy + shape.radius,
        )
    }

    /**
     * Exact signed Euclidean gap between two shapes in pixels (negative if overlapping).
     */
    private fun shapeGapPx(a: HitShape, b: HitShape): Float = when {
        a is RectZone && b is RectZone -> {
            val dx = max(0f, max(a.left - b.right, b.left - a.right))
            val dy = max(0f, max(a.top - b.bottom, b.top - a.bottom))
            if (dx > 0f || dy > 0f) {
                hypot(dx, dy)
            } else {
                val ox = min(a.right, b.right) - max(a.left, b.left)
                val oy = min(a.bottom, b.bottom) - max(a.top, b.top)
                -min(ox, oy)
            }
        }
        a is CircleZone && b is CircleZone ->
            hypot(a.cx - b.cx, a.cy - b.cy) - (a.radius + b.radius)
        a is CircleZone && b is RectZone -> circleRectGapPx(a, b)
        a is RectZone && b is CircleZone -> circleRectGapPx(b, a)
        else -> 0f
    }

    private fun circleRectGapPx(c: CircleZone, r: RectZone): Float {
        val closestX = max(r.left, min(c.cx, r.right))
        val closestY = max(r.top, min(c.cy, r.bottom))
        val dist = hypot(c.cx - closestX, c.cy - closestY)
        return if (dist > 0f) {
            dist - c.radius
        } else {
            val insideDist = min(min(c.cx - r.left, r.right - c.cx), min(c.cy - r.top, r.bottom - c.cy))
            -(insideDist + c.radius)
        }
    }
}
