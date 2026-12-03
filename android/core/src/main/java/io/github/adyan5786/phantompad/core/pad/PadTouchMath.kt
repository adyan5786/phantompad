package io.github.adyan5786.phantompad.core.pad

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure, zero-allocation touch-to-gamepad math for sticks, 8-way d-pad, and triggers.
 * Screen deltas assume +X right and +Y down; stick Y output uses XInput convention (+Y up).
 */
object PadTouchMath {

    const val DEFAULT_STICK_DEADZONE: Float = 0.10f
    const val DEFAULT_DPAD_DEADZONE_RATIO: Float = 0.22f

    fun computeStickPacked(
        dx: Float,
        dy: Float,
        maxRadius: Float,
        deadzone: Float = DEFAULT_STICK_DEADZONE,
    ): Long {
        if (maxRadius <= 0f) return 0L
        val dz = deadzone.coerceIn(0f, 0.99f)
        val rawX = dx / maxRadius
        val rawY = -dy / maxRadius
        val mag = hypot(rawX.toDouble(), rawY.toDouble()).toFloat()
        if (mag <= dz || mag == 0f) return 0L

        val clampedMag = if (mag > 1f) 1f else mag
        val scaled = (clampedMag - dz) / (1f - dz)
        val scaleFactor = scaled / mag

        val outX = (rawX * scaleFactor * Short.MAX_VALUE.toFloat())
            .roundToInt()
            .coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt())
        val outY = (rawY * scaleFactor * Short.MAX_VALUE.toFloat())
            .roundToInt()
            .coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt())
        return packStick(outX.toShort(), outY.toShort())
    }

    fun packStick(x: Short, y: Short): Long =
        (x.toInt() and 0xFFFF).toLong() or ((y.toInt() and 0xFFFF).toLong() shl 16)

    fun unpackStickX(packed: Long): Short = packed.toInt().toShort()

    fun unpackStickY(packed: Long): Short = (packed ushr 16).toInt().toShort()

    /**
     * Maps a touch offset from the d-pad center into an 8-way [PadButtons] mask.
     */
    fun computeDpad8Way(
        dx: Float,
        dy: Float,
        deadzoneRadius: Float,
    ): Int {
        val dz = if (deadzoneRadius < 0f) 0f else deadzoneRadius
        val distSq = dx * dx + dy * dy
        if (distSq <= dz * dz || (dx == 0f && dy == 0f)) {
            return PadButtons.NONE
        }

        val angleDeg = Math.toDegrees(atan2((-dy).toDouble(), dx.toDouble()))
        return when {
            angleDeg >= -22.5 && angleDeg < 22.5 -> PadButtons.D_RIGHT
            angleDeg >= 22.5 && angleDeg < 67.5 -> PadButtons.D_UP or PadButtons.D_RIGHT
            angleDeg >= 67.5 && angleDeg < 112.5 -> PadButtons.D_UP
            angleDeg >= 112.5 && angleDeg < 157.5 -> PadButtons.D_UP or PadButtons.D_LEFT
            angleDeg >= 157.5 || angleDeg < -157.5 -> PadButtons.D_LEFT
            angleDeg >= -157.5 && angleDeg < -112.5 -> PadButtons.D_DOWN or PadButtons.D_LEFT
            angleDeg >= -112.5 && angleDeg < -67.5 -> PadButtons.D_DOWN
            else -> PadButtons.D_DOWN or PadButtons.D_RIGHT
        }
    }

    fun computeTrigger(pressed: Boolean): Int = if (pressed) 255 else 0

    fun computeTriggerAnalog(fraction: Float): Int =
        (fraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
}
