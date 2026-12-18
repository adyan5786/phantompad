package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.PadButtons
import io.github.adyan5786.phantompad.core.pad.WideControllerLayout
import io.github.adyan5786.phantompad.core.pad.WideWidgetType
import io.github.adyan5786.phantompad.core.pad.XboxControllerLayout
import kotlin.math.min

enum class WidgetVisualKind {
    BUTTON_ROUND,
    BUTTON_RECT,
    TRIGGER,
    STICK,
    DPAD_CROSS,
}

enum class WidgetColorRole {
    NEUTRAL,
    ACCENT,
    ABXY_A,
    ABXY_B,
    ABXY_X,
    ABXY_Y,
}

enum class GyroVisualLook {
    DISABLED,
    OFF,
    ON,
}

data class WidgetVisual(
    val widgetId: Int,
    val kind: WidgetVisualKind,
    val shape: HitShape,
    val label: String,
    val colorRole: WidgetColorRole = WidgetColorRole.NEUTRAL,
    val buttonMask: Int = PadButtons.NONE,
    val triggerTarget: TriggerTarget? = null,
    val stickTarget: StickTarget? = null,
    val isGyroControl: Boolean = false,
    val isRecenterControl: Boolean = false,
    val visibleWhen: WidgetVisibilityCondition? = null,
)

data class ControllerWidgetLayout(
    val layoutId: LayoutId,
    val safeBounds: RectZone,
    val hitPadPx: Float,
    val widgets: Array<InputWidget>,
    val visuals: Array<WidgetVisual>,
) {
    fun filterVisible(config: MotionConfig): ControllerWidgetLayout {
        val visibleWidgets = ArrayList<InputWidget>(widgets.size)
        val visibleVisuals = ArrayList<WidgetVisual>(visuals.size)
        for (i in widgets.indices) {
            val w = widgets[i]
            val v = visuals[i]
            val cond = v.visibleWhen ?: w.visibleWhen
            if (cond == null || cond.matches(config)) {
                visibleWidgets.add(w)
                visibleVisuals.add(v)
            }
        }
        return copy(
            widgets = visibleWidgets.toTypedArray(),
            visuals = visibleVisuals.toTypedArray(),
        )
    }

    companion object {
        private val GYRO_VISIBILITY = WidgetVisibilityCondition(
            gyroModes = listOf(GyroMode.TOGGLE, GyroMode.HOLD),
        )
        private val RECENTER_VISIBILITY = WidgetVisibilityCondition(
            motionOutput = MotionOutput.STICK,
            requireTiltOrGyro = true,
        )
        fun build(
            layoutId: LayoutId,
            safeBounds: RectZone,
            hitPadPx: Float = 0f,
        ): ControllerWidgetLayout {
            if (safeBounds.width <= 0f || safeBounds.height <= 0f) {
                return ControllerWidgetLayout(
                    layoutId = layoutId,
                    safeBounds = safeBounds,
                    hitPadPx = 0f,
                    widgets = emptyArray(),
                    visuals = emptyArray(),
                )
            }
            val pad = if (hitPadPx.isFinite() && hitPadPx > 0f) hitPadPx else 0f
            return when (layoutId) {
                LayoutId.XBOX -> buildXbox(safeBounds, pad)
                LayoutId.WIDE -> buildWide(safeBounds, pad)
            }
        }

        private fun padRect(r: RectZone, pad: Float): RectZone =
            RectZone(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad)

        private fun padCircle(c: CircleZone, pad: Float): CircleZone =
            CircleZone(c.cx, c.cy, c.radius + pad)

        private fun clampCircleToBounds(cx: Float, cy: Float, r: Float, bounds: RectZone): CircleZone {
            val maxR = min(bounds.width * 0.5f, bounds.height * 0.5f)
            val clampedR = min(r, maxR)
            val clampedCx = cx.coerceIn(bounds.left + clampedR, bounds.right - clampedR)
            val clampedCy = cy.coerceIn(bounds.top + clampedR, bounds.bottom - clampedR)
            return CircleZone(clampedCx, clampedCy, clampedR)
        }

        private fun clampRectToBounds(l: Float, t: Float, r: Float, b: Float, bounds: RectZone): RectZone {
            val cl = l.coerceIn(bounds.left, bounds.right)
            val ct = t.coerceIn(bounds.top, bounds.bottom)
            val cr = r.coerceIn(cl, bounds.right)
            val cb = b.coerceIn(ct, bounds.bottom)
            return RectZone(cl, ct, cr, cb)
        }

        private fun buildXbox(bounds: RectZone, pad: Float): ControllerWidgetLayout {
            val w = bounds.width
            val h = bounds.height
            val x0 = bounds.left
            val y0 = bounds.top

            val widgets = ArrayList<InputWidget>(13)
            val visuals = ArrayList<WidgetVisual>(13)
            var nextId = 1

            fun addRectButton(l: Float, t: Float, r: Float, b: Float, label: String, mask: Int) {
                val rect = clampRectToBounds(x0 + l * w, y0 + t * h, x0 + r * w, y0 + b * h, bounds)
                val id = nextId++
                widgets.add(ButtonWidget(id = id, hitShape = padRect(rect, pad), buttonMask = mask))
                visuals.add(WidgetVisual(id, WidgetVisualKind.BUTTON_RECT, rect, label, buttonMask = mask))
            }

            fun addTrigger(l: Float, t: Float, r: Float, b: Float, label: String, target: TriggerTarget) {
                val rect = clampRectToBounds(x0 + l * w, y0 + t * h, x0 + r * w, y0 + b * h, bounds)
                val id = nextId++
                widgets.add(TriggerWidget(id = id, hitShape = padRect(rect, pad), spec = TriggerSpec(target)))
                visuals.add(WidgetVisual(id, WidgetVisualKind.TRIGGER, rect, label, triggerTarget = target))
            }

            fun addStick(cxNorm: Float, cyNorm: Float, rPx: Float, label: String, target: StickTarget) {
                val circle = clampCircleToBounds(x0 + cxNorm * w, y0 + cyNorm * h, rPx, bounds)
                val id = nextId++
                val spec = StickSpec(
                    baseCx = circle.cx,
                    baseCy = circle.cy,
                    baseRadius = circle.radius,
                    touchZone = StickSpec.defaultTouchZone(circle.cx, circle.cy, circle.radius),
                    originMode = StickOriginMode.FIXED,
                )
                widgets.add(StickWidget(id = id, target = target, spec = spec))
                visuals.add(WidgetVisual(id, WidgetVisualKind.STICK, circle, label, stickTarget = target))
            }

            fun addFace(cx: Float, cy: Float, r: Float, label: String, role: WidgetColorRole, mask: Int) {
                val circle = clampCircleToBounds(cx, cy, r, bounds)
                val id = nextId++
                widgets.add(ButtonWidget(id = id, hitShape = padCircle(circle, pad), buttonMask = mask))
                visuals.add(WidgetVisual(id, WidgetVisualKind.BUTTON_ROUND, circle, label, colorRole = role, buttonMask = mask))
            }

            addTrigger(0.04f, 0.05f, 0.18f, 0.17f, "LT", TriggerTarget.LEFT)
            addRectButton(0.04f, 0.20f, 0.18f, 0.32f, "LB", PadButtons.LB)
            addTrigger(0.82f, 0.05f, 0.96f, 0.17f, "RT", TriggerTarget.RIGHT)
            addRectButton(0.82f, 0.20f, 0.96f, 0.32f, "RB", PadButtons.RB)
            addRectButton(0.33f, 0.07f, 0.43f, 0.18f, "BACK", PadButtons.BACK)
            addRectButton(0.57f, 0.07f, 0.67f, 0.18f, "START", PadButtons.START)
            run {
                val rect = clampRectToBounds(x0 + 0.44f * w, y0 + 0.28f * h, x0 + 0.56f * w, y0 + 0.38f * h, bounds)
                val id = nextId++
                widgets.add(
                    ButtonWidget(
                        id = id,
                        hitShape = padRect(rect, pad),
                        buttonMask = PadButtons.NONE,
                        isGyroControl = true,
                        visibleWhen = GYRO_VISIBILITY,
                    ),
                )
                visuals.add(
                    WidgetVisual(
                        widgetId = id,
                        kind = WidgetVisualKind.BUTTON_RECT,
                        shape = rect,
                        label = "GYRO",
                        buttonMask = PadButtons.NONE,
                        isGyroControl = true,
                        visibleWhen = GYRO_VISIBILITY,
                    ),
                )
            }
            run {
                val rect = clampRectToBounds(x0 + 0.45f * w, y0 + 0.48f * h, x0 + 0.55f * w, y0 + 0.58f * h, bounds)
                val id = nextId++
                widgets.add(
                    ButtonWidget(
                        id = id,
                        hitShape = padRect(rect, pad),
                        buttonMask = PadButtons.NONE,
                        isRecenterControl = true,
                        visibleWhen = RECENTER_VISIBILITY,
                    ),
                )
                visuals.add(
                    WidgetVisual(
                        widgetId = id,
                        kind = WidgetVisualKind.BUTTON_RECT,
                        shape = rect,
                        label = "RECENTER",
                        buttonMask = PadButtons.NONE,
                        isRecenterControl = true,
                        visibleWhen = RECENTER_VISIBILITY,
                    ),
                )
            }

            val stickR = min(0.085f * w, 0.16f * h)
            addStick(0.15f, 0.55f, stickR, "L", StickTarget.LEFT)
            addStick(0.65f, 0.76f, stickR, "R", StickTarget.RIGHT)

            val dpadCircle = clampCircleToBounds(x0 + 0.35f * w, y0 + 0.76f * h, 0.15f * h, bounds)
            val dpadId = nextId++
            widgets.add(
                DpadWidget(
                    id = dpadId,
                    hitShape = padCircle(dpadCircle, pad),
                    cx = dpadCircle.cx,
                    cy = dpadCircle.cy,
                    deadzoneRadius = dpadCircle.radius * 0.22f,
                ),
            )
            visuals.add(WidgetVisual(dpadId, WidgetVisualKind.DPAD_CROSS, dpadCircle, ""))

            val abxyCx = x0 + 0.85f * w
            val abxyCy = y0 + 0.55f * h
            val abxyOffset = 0.125f * h
            val abxyR = 0.07f * h
            addFace(abxyCx, abxyCy + abxyOffset, abxyR, "A", WidgetColorRole.ABXY_A, PadButtons.A)
            addFace(abxyCx + abxyOffset, abxyCy, abxyR, "B", WidgetColorRole.ABXY_B, PadButtons.B)
            addFace(abxyCx - abxyOffset, abxyCy, abxyR, "X", WidgetColorRole.ABXY_X, PadButtons.X)
            addFace(abxyCx, abxyCy - abxyOffset, abxyR, "Y", WidgetColorRole.ABXY_Y, PadButtons.Y)

            return ControllerWidgetLayout(
                layoutId = LayoutId.XBOX,
                safeBounds = bounds,
                hitPadPx = pad,
                widgets = widgets.toTypedArray(),
                visuals = visuals.toTypedArray(),
            )
        }

        private fun buildWide(bounds: RectZone, pad: Float): ControllerWidgetLayout {
            val w = bounds.width
            val h = bounds.height
            val x0 = bounds.left
            val y0 = bounds.top
            val stickR = 0.278f * 0.5f * h

            val defs = WideControllerLayout.WIDGETS
            val widgets = ArrayList<InputWidget>(defs.size)
            val visuals = ArrayList<WidgetVisual>(defs.size)
            var nextId = 1

            for (i in defs.indices) {
                val def = defs[i]
                if (def.action == XboxControllerLayout.CONTROL_NONE) continue
                val cx = x0 + def.cx * w
                val cy = y0 + def.cy * h
                val halfW = def.w * 0.5f * w
                val halfH = def.h * 0.5f * h
                val rect = clampRectToBounds(cx - halfW, cy - halfH, cx + halfW, cy + halfH, bounds)

                if (def.type == WideWidgetType.STICK) {
                    val target = if (def.action == XboxControllerLayout.CONTROL_LEFT_STICK) {
                        StickTarget.LEFT
                    } else {
                        StickTarget.RIGHT
                    }
                    val label = if (target == StickTarget.LEFT) "L" else "R"
                    val circle = clampCircleToBounds(cx, cy, stickR, bounds)
                    val id = nextId++
                    val spec = StickSpec(
                        baseCx = circle.cx,
                        baseCy = circle.cy,
                        baseRadius = circle.radius,
                        touchZone = StickSpec.defaultTouchZone(circle.cx, circle.cy, circle.radius),
                        originMode = StickOriginMode.FIXED,
                    )
                    widgets.add(StickWidget(id = id, target = target, spec = spec))
                    visuals.add(WidgetVisual(id, WidgetVisualKind.STICK, circle, label, stickTarget = target))
                } else if (def.type == WideWidgetType.TRIGGER) {
                    val target = if (def.action == XboxControllerLayout.CONTROL_LT) {
                        TriggerTarget.LEFT
                    } else {
                        TriggerTarget.RIGHT
                    }
                    val label = if (target == TriggerTarget.LEFT) "ZL" else "ZR"
                    val id = nextId++
                    widgets.add(TriggerWidget(id = id, hitShape = padRect(rect, pad), spec = TriggerSpec(target)))
                    visuals.add(WidgetVisual(id, WidgetVisualKind.TRIGGER, rect, label, triggerTarget = target))
                } else {
                    val id = nextId++
                    val isFace = def.action == XboxControllerLayout.CONTROL_A ||
                        def.action == XboxControllerLayout.CONTROL_B ||
                        def.action == XboxControllerLayout.CONTROL_X ||
                        def.action == XboxControllerLayout.CONTROL_Y
                    if (isFace) {
                        val r = min(rect.width, rect.height) * 0.48f
                        val circle = clampCircleToBounds((rect.left + rect.right) * 0.5f, (rect.top + rect.bottom) * 0.5f, r, bounds)
                        val (label, mask) = when (def.action) {
                            XboxControllerLayout.CONTROL_A -> "B" to PadButtons.A
                            XboxControllerLayout.CONTROL_B -> "A" to PadButtons.B
                            XboxControllerLayout.CONTROL_X -> "Y" to PadButtons.X
                            else -> "X" to PadButtons.Y
                        }
                        widgets.add(ButtonWidget(id = id, hitShape = padCircle(circle, pad), buttonMask = mask))
                        visuals.add(WidgetVisual(id, WidgetVisualKind.BUTTON_ROUND, circle, label, colorRole = WidgetColorRole.NEUTRAL, buttonMask = mask))
                    } else {
                        val (label, mask) = wideButtonInfo(def.action)
                        val isGyro = def.action == XboxControllerLayout.CONTROL_GYRO_TOGGLE
                        val isRecenter = def.action == XboxControllerLayout.CONTROL_RECENTER
                        val visibility = when {
                            isGyro -> GYRO_VISIBILITY
                            isRecenter -> RECENTER_VISIBILITY
                            else -> null
                        }
                        widgets.add(
                            ButtonWidget(
                                id = id,
                                hitShape = padRect(rect, pad),
                                buttonMask = mask,
                                isGyroControl = isGyro,
                                isRecenterControl = isRecenter,
                                visibleWhen = visibility,
                            ),
                        )
                        visuals.add(
                            WidgetVisual(
                                widgetId = id,
                                kind = WidgetVisualKind.BUTTON_RECT,
                                shape = rect,
                                label = label,
                                buttonMask = mask,
                                isGyroControl = isGyro,
                                isRecenterControl = isRecenter,
                                visibleWhen = visibility,
                            ),
                        )
                    }
                }
            }

            return ControllerWidgetLayout(
                layoutId = LayoutId.WIDE,
                safeBounds = bounds,
                hitPadPx = pad,
                widgets = widgets.toTypedArray(),
                visuals = visuals.toTypedArray(),
            )
        }

        private fun wideButtonInfo(action: Int): Pair<String, Int> = when (action) {
            XboxControllerLayout.CONTROL_LB -> "L" to PadButtons.LB
            XboxControllerLayout.CONTROL_RB -> "R" to PadButtons.RB
            XboxControllerLayout.CONTROL_DPAD_UP -> "▲" to PadButtons.D_UP
            XboxControllerLayout.CONTROL_DPAD_DOWN -> "▼" to PadButtons.D_DOWN
            XboxControllerLayout.CONTROL_DPAD_LEFT -> "◀" to PadButtons.D_LEFT
            XboxControllerLayout.CONTROL_DPAD_RIGHT -> "▶" to PadButtons.D_RIGHT
            XboxControllerLayout.CONTROL_START -> "+" to PadButtons.START
            XboxControllerLayout.CONTROL_BACK -> "-" to PadButtons.BACK
            XboxControllerLayout.CONTROL_LS_CLICK -> "LS" to PadButtons.L_STICK
            XboxControllerLayout.CONTROL_RS_CLICK -> "RS" to PadButtons.R_STICK
            XboxControllerLayout.CONTROL_GYRO_TOGGLE -> "GYRO" to PadButtons.NONE
            XboxControllerLayout.CONTROL_RECENTER -> "RECENTER" to PadButtons.NONE
            else -> "" to PadButtons.NONE
        }
    }
}
