package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.input.StickOriginMode
import io.github.adyan5786.phantompad.core.input.StickTarget
import io.github.adyan5786.phantompad.core.input.TriggerTarget
import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.pad.LayoutId
import io.github.adyan5786.phantompad.core.pad.WideControllerLayout
import io.github.adyan5786.phantompad.core.pad.WideWidgetType
import io.github.adyan5786.phantompad.core.pad.XboxControllerLayout

object BuiltinLayouts {
    const val SWITCH_ID: String = "switch"
    const val XBOX_ID: String = "xbox"

    private val GYRO_VISIBILITY = WidgetVisibilitySpec(
        gyroModes = listOf(GyroMode.TOGGLE, GyroMode.HOLD),
    )
    private val RECENTER_VISIBILITY = WidgetVisibilitySpec(
        motionOutput = MotionOutput.STICK,
        motionActive = true,
    )

    val XBOX: LayoutDocument = LayoutDocument(
        schemaVersion = LayoutDocument.CURRENT_SCHEMA_VERSION,
        id = XBOX_ID,
        name = "Xbox",
        description = "Xbox labels, LT RT LB RB, Back and Start",
        author = "PhantomPad",
        widgets = listOf(
            LayoutWidget("lt", WidgetType.TRIGGER, 0.04f, 0.05f, 0.14f, 0.12f, label = "LT", action = LayoutAction.Trigger(TriggerTarget.LEFT)),
            LayoutWidget("lb", WidgetType.BUTTON, 0.04f, 0.20f, 0.14f, 0.12f, label = "LB", action = LayoutAction.GamepadButton(GamepadButtonId.LB)),
            LayoutWidget("rt", WidgetType.TRIGGER, 0.82f, 0.05f, 0.14f, 0.12f, label = "RT", action = LayoutAction.Trigger(TriggerTarget.RIGHT)),
            LayoutWidget("rb", WidgetType.BUTTON, 0.82f, 0.20f, 0.14f, 0.12f, label = "RB", action = LayoutAction.GamepadButton(GamepadButtonId.RB)),
            LayoutWidget("back", WidgetType.BUTTON, 0.33f, 0.07f, 0.10f, 0.11f, label = "BACK", action = LayoutAction.GamepadButton(GamepadButtonId.BACK)),
            LayoutWidget("start", WidgetType.BUTTON, 0.57f, 0.07f, 0.10f, 0.11f, label = "START", action = LayoutAction.GamepadButton(GamepadButtonId.START)),
            LayoutWidget("gyro", WidgetType.BUTTON, 0.44f, 0.28f, 0.12f, 0.10f, label = "GYRO", action = LayoutAction.MotionSwitch, visibleWhen = GYRO_VISIBILITY),
            LayoutWidget("recenter", WidgetType.BUTTON, 0.45f, 0.48f, 0.10f, 0.10f, label = "RECENTER", action = LayoutAction.Recenter, visibleWhen = RECENTER_VISIBILITY),
            LayoutWidget(
                id = "left_stick",
                type = WidgetType.STICK,
                x = 0.065f,
                y = 0.39f,
                w = 0.17f,
                h = 0.32f,
                label = "L",
                stickOptions = StickOptions(target = StickTarget.LEFT, originMode = StickOriginMode.FIXED, travelRadius = 0.16f),
            ),
            LayoutWidget(
                id = "right_stick",
                type = WidgetType.STICK,
                x = 0.565f,
                y = 0.60f,
                w = 0.17f,
                h = 0.32f,
                label = "R",
                stickOptions = StickOptions(target = StickTarget.RIGHT, originMode = StickOriginMode.FIXED, travelRadius = 0.16f),
            ),
            LayoutWidget("dpad", WidgetType.DPAD, 0.26f, 0.61f, 0.18f, 0.30f),
            LayoutWidget("a", WidgetType.BUTTON, 0.81f, 0.605f, 0.08f, 0.14f, label = "A", iconId = "circle", colorToken = "abxy_a", action = LayoutAction.GamepadButton(GamepadButtonId.A)),
            LayoutWidget("b", WidgetType.BUTTON, 0.88f, 0.48f, 0.08f, 0.14f, label = "B", iconId = "circle", colorToken = "abxy_b", action = LayoutAction.GamepadButton(GamepadButtonId.B)),
            LayoutWidget("x", WidgetType.BUTTON, 0.74f, 0.48f, 0.08f, 0.14f, label = "X", iconId = "circle", colorToken = "abxy_x", action = LayoutAction.GamepadButton(GamepadButtonId.X)),
            LayoutWidget("y", WidgetType.BUTTON, 0.81f, 0.355f, 0.08f, 0.14f, label = "Y", iconId = "circle", colorToken = "abxy_y", action = LayoutAction.GamepadButton(GamepadButtonId.Y)),
        ),
    )

    val SWITCH: LayoutDocument = LayoutDocument(
        schemaVersion = LayoutDocument.CURRENT_SCHEMA_VERSION,
        id = SWITCH_ID,
        name = "Switch",
        description = "Switch-style labels, ZL ZR L R, - and +",
        author = "PhantomPad",
        widgets = buildSwitchWidgets(),
    )

    val ALL: List<LayoutDocument> = listOf(SWITCH, XBOX)

    fun forLayoutId(layoutId: LayoutId): LayoutDocument = when (layoutId) {
        LayoutId.WIDE -> SWITCH
        LayoutId.XBOX -> XBOX
    }

    fun layoutIdFor(doc: LayoutDocument): LayoutId =
        if (doc.id == XBOX_ID) LayoutId.XBOX else LayoutId.WIDE

    private fun buildSwitchWidgets(): List<LayoutWidget> {
        val result = ArrayList<LayoutWidget>(WideControllerLayout.WIDGETS.size)
        for (def in WideControllerLayout.WIDGETS) {
            if (def.action == XboxControllerLayout.CONTROL_NONE) continue
            val x = (def.cx - def.w * 0.5f).coerceIn(0f, 1f)
            val y = (def.cy - def.h * 0.5f).coerceIn(0f, 1f)
            val w = def.w.coerceAtMost(1f - x)
            val h = def.h.coerceAtMost(1f - y)
            when (def.type) {
                WideWidgetType.STICK -> {
                    val target = if (def.action == XboxControllerLayout.CONTROL_LEFT_STICK) StickTarget.LEFT else StickTarget.RIGHT
                    val label = if (target == StickTarget.LEFT) "L" else "R"
                    result.add(
                        LayoutWidget(
                            id = def.id,
                            type = WidgetType.STICK,
                            x = x,
                            y = y,
                            w = w,
                            h = h,
                            label = label,
                            stickOptions = StickOptions(target = target, originMode = StickOriginMode.FIXED, travelRadius = 0.139f),
                        ),
                    )
                }
                WideWidgetType.TRIGGER -> {
                    val target = if (def.action == XboxControllerLayout.CONTROL_LT) TriggerTarget.LEFT else TriggerTarget.RIGHT
                    val label = if (target == TriggerTarget.LEFT) "ZL" else "ZR"
                    result.add(
                        LayoutWidget(
                            id = def.id,
                            type = WidgetType.TRIGGER,
                            x = x,
                            y = y,
                            w = w,
                            h = h,
                            label = label,
                            action = LayoutAction.Trigger(target),
                        ),
                    )
                }
                else -> {
                    val isFace = def.action == XboxControllerLayout.CONTROL_A ||
                        def.action == XboxControllerLayout.CONTROL_B ||
                        def.action == XboxControllerLayout.CONTROL_X ||
                        def.action == XboxControllerLayout.CONTROL_Y
                    val (label, action) = when (def.action) {
                        XboxControllerLayout.CONTROL_A -> "B" to LayoutAction.GamepadButton(GamepadButtonId.A)
                        XboxControllerLayout.CONTROL_B -> "A" to LayoutAction.GamepadButton(GamepadButtonId.B)
                        XboxControllerLayout.CONTROL_X -> "Y" to LayoutAction.GamepadButton(GamepadButtonId.X)
                        XboxControllerLayout.CONTROL_Y -> "X" to LayoutAction.GamepadButton(GamepadButtonId.Y)
                        XboxControllerLayout.CONTROL_LB -> "L" to LayoutAction.GamepadButton(GamepadButtonId.LB)
                        XboxControllerLayout.CONTROL_RB -> "R" to LayoutAction.GamepadButton(GamepadButtonId.RB)
                        XboxControllerLayout.CONTROL_DPAD_UP -> "▲" to LayoutAction.GamepadButton(GamepadButtonId.D_UP)
                        XboxControllerLayout.CONTROL_DPAD_DOWN -> "▼" to LayoutAction.GamepadButton(GamepadButtonId.D_DOWN)
                        XboxControllerLayout.CONTROL_DPAD_LEFT -> "◀" to LayoutAction.GamepadButton(GamepadButtonId.D_LEFT)
                        XboxControllerLayout.CONTROL_DPAD_RIGHT -> "▶" to LayoutAction.GamepadButton(GamepadButtonId.D_RIGHT)
                        XboxControllerLayout.CONTROL_START -> "+" to LayoutAction.GamepadButton(GamepadButtonId.START)
                        XboxControllerLayout.CONTROL_BACK -> "-" to LayoutAction.GamepadButton(GamepadButtonId.BACK)
                        XboxControllerLayout.CONTROL_LS_CLICK -> "LS" to LayoutAction.GamepadButton(GamepadButtonId.L_STICK)
                        XboxControllerLayout.CONTROL_RS_CLICK -> "RS" to LayoutAction.GamepadButton(GamepadButtonId.R_STICK)
                        XboxControllerLayout.CONTROL_GYRO_TOGGLE -> "GYRO" to LayoutAction.MotionSwitch
                        XboxControllerLayout.CONTROL_RECENTER -> "RECENTER" to LayoutAction.Recenter
                        else -> "" to null
                    }
                    val vis = when (def.action) {
                        XboxControllerLayout.CONTROL_GYRO_TOGGLE -> GYRO_VISIBILITY
                        XboxControllerLayout.CONTROL_RECENTER -> RECENTER_VISIBILITY
                        else -> null
                    }
                    result.add(
                        LayoutWidget(
                            id = def.id,
                            type = WidgetType.BUTTON,
                            x = x,
                            y = y,
                            w = w,
                            h = h,
                            label = label,
                            iconId = if (isFace) "circle" else null,
                            action = action,
                            visibleWhen = vis,
                        ),
                    )
                }
            }
        }
        return result
    }
}
