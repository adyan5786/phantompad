package io.github.adyan5786.phantompad.core.pad

import kotlin.math.min

/**
 * Hard-coded landscape Xbox-style control geometry computed from canvas pixel dimensions.
 */
class XboxControllerLayout {

    var width: Float = 0f
        private set
    var height: Float = 0f
        private set

    var leftStickCx: Float = 0f
        private set
    var leftStickCy: Float = 0f
        private set
    var stickRadius: Float = 0f
        private set

    var rightStickCx: Float = 0f
        private set
    var rightStickCy: Float = 0f
        private set

    var dpadCx: Float = 0f
        private set
    var dpadCy: Float = 0f
        private set
    var dpadRadius: Float = 0f
        private set

    var abxyRadius: Float = 0f
        private set
    var aCx: Float = 0f
        private set
    var aCy: Float = 0f
        private set
    var bCx: Float = 0f
        private set
    var bCy: Float = 0f
        private set
    var xCx: Float = 0f
        private set
    var xCy: Float = 0f
        private set
    var yCx: Float = 0f
        private set
    var yCy: Float = 0f
        private set

    // Rects stored as left, top, right, bottom
    var ltLeft: Float = 0f; private set; var ltTop: Float = 0f; private set
    var ltRight: Float = 0f; private set; var ltBottom: Float = 0f; private set

    var lbLeft: Float = 0f; private set; var lbTop: Float = 0f; private set
    var lbRight: Float = 0f; private set; var lbBottom: Float = 0f; private set

    var rtLeft: Float = 0f; private set; var rtTop: Float = 0f; private set
    var rtRight: Float = 0f; private set; var rtBottom: Float = 0f; private set

    var rbLeft: Float = 0f; private set; var rbTop: Float = 0f; private set
    var rbRight: Float = 0f; private set; var rbBottom: Float = 0f; private set

    var backLeft: Float = 0f; private set; var backTop: Float = 0f; private set
    var backRight: Float = 0f; private set; var backBottom: Float = 0f; private set

    var startLeft: Float = 0f; private set; var startTop: Float = 0f; private set
    var startRight: Float = 0f; private set; var startBottom: Float = 0f; private set

    fun update(widthPx: Float, heightPx: Float): Boolean {
        if (widthPx <= 0f || heightPx <= 0f) return false
        if (widthPx == width && heightPx == height) return false
        width = widthPx
        height = heightPx

        stickRadius = min(0.085f * widthPx, 0.16f * heightPx)
        leftStickCx = 0.15f * widthPx
        leftStickCy = 0.55f * heightPx

        rightStickCx = 0.65f * widthPx
        rightStickCy = 0.76f * heightPx

        dpadCx = 0.35f * widthPx
        dpadCy = 0.76f * heightPx
        dpadRadius = 0.15f * heightPx

        val abxyCx = 0.85f * widthPx
        val abxyCy = 0.55f * heightPx
        val abxyOffset = 0.125f * heightPx
        abxyRadius = 0.07f * heightPx
        aCx = abxyCx; aCy = abxyCy + abxyOffset
        bCx = abxyCx + abxyOffset; bCy = abxyCy
        xCx = abxyCx - abxyOffset; xCy = abxyCy
        yCx = abxyCx; yCy = abxyCy - abxyOffset

        ltLeft = 0.04f * widthPx; ltTop = 0.05f * heightPx
        ltRight = 0.18f * widthPx; ltBottom = 0.17f * heightPx

        lbLeft = 0.04f * widthPx; lbTop = 0.20f * heightPx
        lbRight = 0.18f * widthPx; lbBottom = 0.32f * heightPx

        rtLeft = 0.82f * widthPx; rtTop = 0.05f * heightPx
        rtRight = 0.96f * widthPx; rtBottom = 0.17f * heightPx

        rbLeft = 0.82f * widthPx; rbTop = 0.20f * heightPx
        rbRight = 0.96f * widthPx; rbBottom = 0.32f * heightPx

        backLeft = 0.33f * widthPx; backTop = 0.07f * heightPx
        backRight = 0.43f * widthPx; backBottom = 0.18f * heightPx

        startLeft = 0.57f * widthPx; startTop = 0.07f * heightPx
        startRight = 0.67f * widthPx; startBottom = 0.18f * heightPx
        return true
    }

    fun hitTest(px: Float, py: Float): Int {
        if (inCircle(px, py, leftStickCx, leftStickCy, stickRadius)) return CONTROL_LEFT_STICK
        if (inCircle(px, py, rightStickCx, rightStickCy, stickRadius)) return CONTROL_RIGHT_STICK
        if (inCircle(px, py, dpadCx, dpadCy, dpadRadius)) return CONTROL_DPAD
        if (inCircle(px, py, aCx, aCy, abxyRadius)) return CONTROL_A
        if (inCircle(px, py, bCx, bCy, abxyRadius)) return CONTROL_B
        if (inCircle(px, py, xCx, xCy, abxyRadius)) return CONTROL_X
        if (inCircle(px, py, yCx, yCy, abxyRadius)) return CONTROL_Y
        if (inRect(px, py, ltLeft, ltTop, ltRight, ltBottom)) return CONTROL_LT
        if (inRect(px, py, lbLeft, lbTop, lbRight, lbBottom)) return CONTROL_LB
        if (inRect(px, py, rtLeft, rtTop, rtRight, rtBottom)) return CONTROL_RT
        if (inRect(px, py, rbLeft, rbTop, rbRight, rbBottom)) return CONTROL_RB
        if (inRect(px, py, backLeft, backTop, backRight, backBottom)) return CONTROL_BACK
        if (inRect(px, py, startLeft, startTop, startRight, startBottom)) return CONTROL_START
        return CONTROL_NONE
    }

    companion object {
        const val CONTROL_NONE: Int = -1
        const val CONTROL_LEFT_STICK: Int = 0
        const val CONTROL_RIGHT_STICK: Int = 1
        const val CONTROL_DPAD: Int = 2
        const val CONTROL_A: Int = 3
        const val CONTROL_B: Int = 4
        const val CONTROL_X: Int = 5
        const val CONTROL_Y: Int = 6
        const val CONTROL_LB: Int = 7
        const val CONTROL_RB: Int = 8
        const val CONTROL_LT: Int = 9
        const val CONTROL_RT: Int = 10
        const val CONTROL_BACK: Int = 11
        const val CONTROL_START: Int = 12
        const val CONTROL_DPAD_UP: Int = 13
        const val CONTROL_DPAD_DOWN: Int = 14
        const val CONTROL_DPAD_LEFT: Int = 15
        const val CONTROL_DPAD_RIGHT: Int = 16
        const val CONTROL_LS_CLICK: Int = 17
        const val CONTROL_RS_CLICK: Int = 18
        const val CONTROL_GYRO_TOGGLE: Int = 19
        const val CONTROL_RECENTER: Int = 20

        private fun inCircle(px: Float, py: Float, cx: Float, cy: Float, r: Float): Boolean {
            val dx = px - cx
            val dy = py - cy
            return dx * dx + dy * dy <= r * r
        }

        private fun inRect(px: Float, py: Float, l: Float, t: Float, r: Float, b: Float): Boolean =
            px >= l && px <= r && py >= t && py <= b
    }
}
