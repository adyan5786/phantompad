package io.github.adyan5786.phantompad.core.pad

/**
 * Zero-allocation multitouch state tracker keyed by pointerId.
 * Produces PadState primitives via [PadTouchMath] and reports whether output state changed.
 */
class ControllerTouchTracker(
    val layout: XboxControllerLayout = XboxControllerLayout(),
    val wideLayout: WideControllerLayout = WideControllerLayout(),
    val layoutId: LayoutId = LayoutId.XBOX,
    private val stickDeadzone: Float = PadTouchMath.DEFAULT_STICK_DEADZONE,
    private val dpadDeadzoneRatio: Float = PadTouchMath.DEFAULT_DPAD_DEADZONE_RATIO,
) {
    private val pointerIds = LongArray(MAX_POINTERS)
    private val pointerActive = BooleanArray(MAX_POINTERS)
    private val pointerControl = IntArray(MAX_POINTERS) { XboxControllerLayout.CONTROL_NONE }
    private val pointerX = FloatArray(MAX_POINTERS)
    private val pointerY = FloatArray(MAX_POINTERS)

    var buttons: Int = 0
        private set
    var leftX: Short = 0
        private set
    var leftY: Short = 0
        private set
    var rightX: Short = 0
        private set
    var rightY: Short = 0
        private set
    var leftTrigger: Int = 0
        private set
    var rightTrigger: Int = 0
        private set
    var gyroEnabled: Boolean = false
        private set

    fun onPointerDown(pointerId: Long, x: Float, y: Float): Boolean {
        var slot = findSlot(pointerId)
        if (slot < 0) {
            slot = findFreeSlot()
            if (slot < 0) return false
        }
        val control = if (layoutId == LayoutId.WIDE) wideLayout.hitTest(x, y) else layout.hitTest(x, y)
        if (control == XboxControllerLayout.CONTROL_NONE) {
            pointerActive[slot] = false
            pointerControl[slot] = XboxControllerLayout.CONTROL_NONE
            return false
        }
        if (control == XboxControllerLayout.CONTROL_GYRO_TOGGLE) {
            gyroEnabled = !gyroEnabled
            pointerActive[slot] = false
            pointerControl[slot] = XboxControllerLayout.CONTROL_NONE
            return false
        }
        pointerIds[slot] = pointerId
        pointerActive[slot] = true
        pointerControl[slot] = control
        pointerX[slot] = x
        pointerY[slot] = y
        return recomputeState()
    }

    fun onPointerMove(pointerId: Long, x: Float, y: Float): Boolean {
        val slot = findSlot(pointerId)
        if (slot < 0) return false
        val control = pointerControl[slot]
        if (control != XboxControllerLayout.CONTROL_LEFT_STICK &&
            control != XboxControllerLayout.CONTROL_RIGHT_STICK &&
            control != XboxControllerLayout.CONTROL_DPAD
        ) {
            return false
        }
        if (pointerX[slot] == x && pointerY[slot] == y) return false
        pointerX[slot] = x
        pointerY[slot] = y
        return recomputeState()
    }

    fun onPointerUp(pointerId: Long): Boolean {
        val slot = findSlot(pointerId)
        if (slot < 0) return false
        pointerActive[slot] = false
        pointerControl[slot] = XboxControllerLayout.CONTROL_NONE
        return recomputeState()
    }

    fun resetAll(): Boolean {
        var anyActive = false
        for (i in 0 until MAX_POINTERS) {
            if (pointerActive[i]) {
                pointerActive[i] = false
                pointerControl[i] = XboxControllerLayout.CONTROL_NONE
                anyActive = true
            }
        }
        return if (anyActive) recomputeState() else false
    }

    fun snapshotPadState(): PadState = PadState(
        buttons = buttons,
        leftX = leftX,
        leftY = leftY,
        rightX = rightX,
        rightY = rightY,
        leftTrigger = leftTrigger,
        rightTrigger = rightTrigger,
    )

    private fun findSlot(pointerId: Long): Int {
        for (i in 0 until MAX_POINTERS) {
            if (pointerActive[i] && pointerIds[i] == pointerId) return i
        }
        return -1
    }

    private fun findFreeSlot(): Int {
        for (i in 0 until MAX_POINTERS) {
            if (!pointerActive[i]) return i
        }
        return -1
    }

    private fun recomputeState(): Boolean {
        var newButtons = 0
        var newLeftPacked = 0L
        var newRightPacked = 0L
        var ltPressed = false
        var rtPressed = false

        for (i in 0 until MAX_POINTERS) {
            if (!pointerActive[i]) continue
            when (pointerControl[i]) {
                XboxControllerLayout.CONTROL_LEFT_STICK -> {
                    val cx = if (layoutId == LayoutId.WIDE) wideLayout.leftStickCx else layout.leftStickCx
                    val cy = if (layoutId == LayoutId.WIDE) wideLayout.leftStickCy else layout.leftStickCy
                    val r = if (layoutId == LayoutId.WIDE) wideLayout.stickRadius else layout.stickRadius
                    newLeftPacked = PadTouchMath.computeStickPacked(
                        pointerX[i] - cx,
                        pointerY[i] - cy,
                        r,
                        stickDeadzone,
                    )
                }
                XboxControllerLayout.CONTROL_RIGHT_STICK -> {
                    val cx = if (layoutId == LayoutId.WIDE) wideLayout.rightStickCx else layout.rightStickCx
                    val cy = if (layoutId == LayoutId.WIDE) wideLayout.rightStickCy else layout.rightStickCy
                    val r = if (layoutId == LayoutId.WIDE) wideLayout.stickRadius else layout.stickRadius
                    newRightPacked = PadTouchMath.computeStickPacked(
                        pointerX[i] - cx,
                        pointerY[i] - cy,
                        r,
                        stickDeadzone,
                    )
                }
                XboxControllerLayout.CONTROL_DPAD -> {
                    newButtons = newButtons or PadTouchMath.computeDpad8Way(
                        pointerX[i] - layout.dpadCx,
                        pointerY[i] - layout.dpadCy,
                        layout.dpadRadius * dpadDeadzoneRatio,
                    )
                }
                XboxControllerLayout.CONTROL_A -> newButtons = newButtons or PadButtons.A
                XboxControllerLayout.CONTROL_B -> newButtons = newButtons or PadButtons.B
                XboxControllerLayout.CONTROL_X -> newButtons = newButtons or PadButtons.X
                XboxControllerLayout.CONTROL_Y -> newButtons = newButtons or PadButtons.Y
                XboxControllerLayout.CONTROL_LB -> newButtons = newButtons or PadButtons.LB
                XboxControllerLayout.CONTROL_DPAD_UP -> newButtons = newButtons or PadButtons.D_UP
                XboxControllerLayout.CONTROL_DPAD_DOWN -> newButtons = newButtons or PadButtons.D_DOWN
                XboxControllerLayout.CONTROL_DPAD_LEFT -> newButtons = newButtons or PadButtons.D_LEFT
                XboxControllerLayout.CONTROL_DPAD_RIGHT -> newButtons = newButtons or PadButtons.D_RIGHT
                XboxControllerLayout.CONTROL_LS_CLICK -> newButtons = newButtons or PadButtons.L_STICK
                XboxControllerLayout.CONTROL_RS_CLICK -> newButtons = newButtons or PadButtons.R_STICK
                XboxControllerLayout.CONTROL_RB -> newButtons = newButtons or PadButtons.RB
                XboxControllerLayout.CONTROL_BACK -> newButtons = newButtons or PadButtons.BACK
                XboxControllerLayout.CONTROL_START -> newButtons = newButtons or PadButtons.START
                XboxControllerLayout.CONTROL_LT -> ltPressed = true
                XboxControllerLayout.CONTROL_RT -> rtPressed = true
            }
        }

        val newLX = PadTouchMath.unpackStickX(newLeftPacked)
        val newLY = PadTouchMath.unpackStickY(newLeftPacked)
        val newRX = PadTouchMath.unpackStickX(newRightPacked)
        val newRY = PadTouchMath.unpackStickY(newRightPacked)
        val newLT = PadTouchMath.computeTrigger(ltPressed)
        val newRT = PadTouchMath.computeTrigger(rtPressed)

        val changed = newButtons != buttons ||
            newLX != leftX ||
            newLY != leftY ||
            newRX != rightX ||
            newRY != rightY ||
            newLT != leftTrigger ||
            newRT != rightTrigger

        buttons = newButtons
        leftX = newLX
        leftY = newLY
        rightX = newRX
        rightY = newRY
        leftTrigger = newLT
        rightTrigger = newRT
        return changed
    }

    private companion object {
        const val MAX_POINTERS = 16
    }
}
