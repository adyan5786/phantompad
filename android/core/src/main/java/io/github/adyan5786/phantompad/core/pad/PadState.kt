package io.github.adyan5786.phantompad.core.pad

object PadButtons {
    const val NONE: Int = 0
    const val A: Int = 1 shl 0
    const val B: Int = 1 shl 1
    const val X: Int = 1 shl 2
    const val Y: Int = 1 shl 3
    const val LB: Int = 1 shl 4
    const val RB: Int = 1 shl 5
    const val BACK: Int = 1 shl 6
    const val START: Int = 1 shl 7
    const val L_STICK: Int = 1 shl 8
    const val R_STICK: Int = 1 shl 9
    const val D_UP: Int = 1 shl 10
    const val D_DOWN: Int = 1 shl 11
    const val D_LEFT: Int = 1 shl 12
    const val D_RIGHT: Int = 1 shl 13
    const val GUIDE: Int = 1 shl 14
    const val ALL_VALID: Int = 0x7FFF
}

data class PadState(
    val buttons: Int,
    val leftX: Short,
    val leftY: Short,
    val rightX: Short,
    val rightY: Short,
    val leftTrigger: Int,
    val rightTrigger: Int,
) {
    fun normalize(): PadState = normalize(
        buttons = buttons,
        leftX = leftX.toInt(),
        leftY = leftY.toInt(),
        rightX = rightX.toInt(),
        rightY = rightY.toInt(),
        leftTrigger = leftTrigger,
        rightTrigger = rightTrigger,
    )

    companion object {
        val NEUTRAL = PadState(PadButtons.NONE, 0, 0, 0, 0, 0, 0)

        fun normalize(
            buttons: Int,
            leftX: Int,
            leftY: Int,
            rightX: Int,
            rightY: Int,
            leftTrigger: Int,
            rightTrigger: Int,
        ): PadState = PadState(
            buttons = buttons and PadButtons.ALL_VALID,
            leftX = clampAxis(leftX),
            leftY = clampAxis(leftY),
            rightX = clampAxis(rightX),
            rightY = clampAxis(rightY),
            leftTrigger = clampTrigger(leftTrigger),
            rightTrigger = clampTrigger(rightTrigger),
        )

        private fun clampAxis(value: Int): Short =
            value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

        private fun clampTrigger(value: Int): Int =
            value.coerceIn(0, 255)
    }
}
