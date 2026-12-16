package io.github.adyan5786.phantompad.core.pad

enum class LayoutId {
    XBOX,
    WIDE,
}

enum class WideWidgetType {
    BUTTON,
    TRIGGER,
    STICK,
    TOGGLE,
}

data class WideWidgetDef(
    val id: String,
    val type: WideWidgetType,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float,
    val action: Int,
)

/**
 * Hard-coded landscape Wide control geometry as a pure normalized 0..1 data list (y down),
 * with zero-allocation pixel-space hit-testing.
 */
class WideControllerLayout {

    val widgets: List<WideWidgetDef> = WIDGETS

    var width: Float = 0f
        private set
    var height: Float = 0f
        private set

    var leftStickCx: Float = 0f
        private set
    var leftStickCy: Float = 0f
        private set
    var rightStickCx: Float = 0f
        private set
    var rightStickCy: Float = 0f
        private set
    var stickRadius: Float = 0f
        private set

    private val lefts = FloatArray(WIDGETS.size)
    private val tops = FloatArray(WIDGETS.size)
    private val rights = FloatArray(WIDGETS.size)
    private val bottoms = FloatArray(WIDGETS.size)

    fun update(widthPx: Float, heightPx: Float): Boolean {
        if (widthPx <= 0f || heightPx <= 0f) return false
        if (widthPx == width && heightPx == height) return false
        width = widthPx
        height = heightPx

        stickRadius = 0.278f * 0.5f * heightPx
        for (i in WIDGETS.indices) {
            val w = WIDGETS[i]
            val cxPx = w.cx * widthPx
            val cyPx = w.cy * heightPx
            val halfW = w.w * 0.5f * widthPx
            val halfH = w.h * 0.5f * heightPx
            lefts[i] = cxPx - halfW
            tops[i] = cyPx - halfH
            rights[i] = cxPx + halfW
            bottoms[i] = cyPx + halfH
            if (w.action == XboxControllerLayout.CONTROL_LEFT_STICK) {
                leftStickCx = cxPx
                leftStickCy = cyPx
            } else if (w.action == XboxControllerLayout.CONTROL_RIGHT_STICK) {
                rightStickCx = cxPx
                rightStickCy = cyPx
            }
        }
        return true
    }

    fun leftPx(index: Int): Float = lefts[index]
    fun topPx(index: Int): Float = tops[index]
    fun rightPx(index: Int): Float = rights[index]
    fun bottomPx(index: Int): Float = bottoms[index]

    fun hitTest(px: Float, py: Float): Int {
        val rSq = stickRadius * stickRadius
        for (i in WIDGETS.indices) {
            val w = WIDGETS[i]
            if (w.type == WideWidgetType.STICK) {
                val dx = px - (w.cx * width)
                val dy = py - (w.cy * height)
                if (dx * dx + dy * dy <= rSq) return w.action
            } else {
                if (px in lefts[i]..rights[i] && py in tops[i]..bottoms[i]) {
                    return w.action
                }
            }
        }
        return XboxControllerLayout.CONTROL_NONE
    }

    companion object {
        private const val STICK_DIAMETER_H = 0.278f
        private const val STICK_W_NORM = STICK_DIAMETER_H * 9f / 16f

        val WIDGETS: List<WideWidgetDef> = listOf(
            WideWidgetDef("lt", WideWidgetType.TRIGGER, 0.091f, 0.079f, 0.169f, 0.145f, XboxControllerLayout.CONTROL_LT),
            WideWidgetDef("lb", WideWidgetType.BUTTON, 0.263f, 0.079f, 0.168f, 0.145f, XboxControllerLayout.CONTROL_LB),
            WideWidgetDef("gyro", WideWidgetType.TOGGLE, 0.499f, 0.102f, 0.149f, 0.149f, XboxControllerLayout.CONTROL_GYRO_TOGGLE),
            WideWidgetDef("rb", WideWidgetType.BUTTON, 0.739f, 0.079f, 0.169f, 0.145f, XboxControllerLayout.CONTROL_RB),
            WideWidgetDef("rt", WideWidgetType.TRIGGER, 0.911f, 0.079f, 0.168f, 0.145f, XboxControllerLayout.CONTROL_RT),

            WideWidgetDef("dpad_up", WideWidgetType.BUTTON, 0.133f, 0.248f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_DPAD_UP),
            WideWidgetDef("dpad_left", WideWidgetType.BUTTON, 0.061f, 0.393f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_DPAD_LEFT),
            WideWidgetDef("dpad_right", WideWidgetType.BUTTON, 0.205f, 0.383f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_DPAD_RIGHT),
            WideWidgetDef("dpad_down", WideWidgetType.BUTTON, 0.133f, 0.531f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_DPAD_DOWN),

            WideWidgetDef("back", WideWidgetType.BUTTON, 0.340f, 0.329f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_BACK),
            WideWidgetDef("ls_click", WideWidgetType.BUTTON, 0.380f, 0.496f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_LS_CLICK),
            WideWidgetDef("start", WideWidgetType.BUTTON, 0.644f, 0.328f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_START),
            WideWidgetDef("rs_click", WideWidgetType.BUTTON, 0.600f, 0.495f, 0.079f, 0.160f, XboxControllerLayout.CONTROL_RS_CLICK),
            WideWidgetDef("recenter", WideWidgetType.BUTTON, 0.495f, 0.600f, 0.110f, 0.110f, XboxControllerLayout.CONTROL_RECENTER),

            WideWidgetDef("y", WideWidgetType.BUTTON, 0.850f, 0.257f, 0.089f, 0.176f, XboxControllerLayout.CONTROL_Y),
            WideWidgetDef("x", WideWidgetType.BUTTON, 0.766f, 0.423f, 0.089f, 0.176f, XboxControllerLayout.CONTROL_X),
            WideWidgetDef("b", WideWidgetType.BUTTON, 0.931f, 0.423f, 0.089f, 0.176f, XboxControllerLayout.CONTROL_B),
            WideWidgetDef("a", WideWidgetType.BUTTON, 0.849f, 0.588f, 0.089f, 0.176f, XboxControllerLayout.CONTROL_A),

            WideWidgetDef("left_stick", WideWidgetType.STICK, 0.297f, 0.779f, STICK_W_NORM, STICK_DIAMETER_H, XboxControllerLayout.CONTROL_LEFT_STICK),
            WideWidgetDef("right_stick", WideWidgetType.STICK, 0.684f, 0.779f, STICK_W_NORM, STICK_DIAMETER_H, XboxControllerLayout.CONTROL_RIGHT_STICK),
            WideWidgetDef("disconnect", WideWidgetType.BUTTON, 0.500f, 0.930f, 0.100f, 0.120f, XboxControllerLayout.CONTROL_NONE),
        )
    }
}
