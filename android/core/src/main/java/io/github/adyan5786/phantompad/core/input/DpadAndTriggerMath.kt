package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.pad.PadButtons
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure 8-way D-pad math with radial and angular hysteresis to prevent boundary flicker.
 * Screen deltas assume +X right, +Y down.
 */
object DpadMath {
    const val DEFAULT_DEADZONE_RADIUS: Float = 20f
    const val DEFAULT_ANGULAR_HYSTERESIS_DEG: Float = 6f
    const val DEFAULT_RADIAL_HYSTERESIS_RATIO: Float = 0.15f

    private const val TAN_22_5: Float = 0.41421357f // tan(22.5 deg)
    private const val INV_SQRT2: Float = 0.70710677f

    fun compute8Way(
        dx: Float,
        dy: Float,
        previousMask: Int = PadButtons.NONE,
        deadzoneRadius: Float = DEFAULT_DEADZONE_RADIUS,
        angularHysteresisDeg: Float = DEFAULT_ANGULAR_HYSTERESIS_DEG,
        radialHysteresisRatio: Float = DEFAULT_RADIAL_HYSTERESIS_RATIO,
    ): Int {
        if (!dx.isFinite() || !dy.isFinite()) return PadButtons.NONE
        val dz = if (deadzoneRadius.isFinite() && deadzoneRadius > 0f) deadzoneRadius else 0f
        val ratio = if (radialHysteresisRatio.isFinite()) radialHysteresisRatio.coerceIn(0f, 0.9f) else 0f
        val prev = previousMask and DPAD_ALL_MASK
        val effectiveDz = if (prev != PadButtons.NONE) dz * (1f - ratio) else dz

        val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!mag.isFinite() || mag == 0f || mag <= effectiveDz) {
            return PadButtons.NONE
        }

        val ux = dx / mag
        val uy = -dy / mag // +Y up

        if (prev != PadButtons.NONE) {
            val hystDeg = if (angularHysteresisDeg.isFinite()) angularHysteresisDeg.coerceIn(0f, 22f) else 0f
            val stickyHalfAngleRad = (22.5 + hystDeg.toDouble()) * (PI / 180.0)
            val cosSticky = cos(stickyHalfAngleRad).toFloat()
            val dot = directionDot(prev, ux, uy)
            if (dot >= cosSticky) {
                return prev
            }
        }

        return nominalSectorMask(ux, uy)
    }

    private fun nominalSectorMask(ux: Float, uy: Float): Int {
        val ax = abs(ux)
        val ay = abs(uy)
        val horiz = if (ax >= ay * TAN_22_5) {
            if (ux >= 0f) PadButtons.D_RIGHT else PadButtons.D_LEFT
        } else {
            0
        }
        val vert = if (ay >= ax * TAN_22_5) {
            if (uy >= 0f) PadButtons.D_UP else PadButtons.D_DOWN
        } else {
            0
        }
        return horiz or vert
    }

    private fun directionDot(mask: Int, ux: Float, uy: Float): Float {
        var dirX = 0f
        var dirY = 0f
        if ((mask and PadButtons.D_RIGHT) != 0) dirX += 1f
        if ((mask and PadButtons.D_LEFT) != 0) dirX -= 1f
        if ((mask and PadButtons.D_UP) != 0) dirY += 1f
        if ((mask and PadButtons.D_DOWN) != 0) dirY -= 1f
        if (dirX == 0f && dirY == 0f) return -2f
        if (dirX != 0f && dirY != 0f) {
            dirX *= INV_SQRT2
            dirY *= INV_SQRT2
        }
        return dirX * ux + dirY * uy
    }

    private const val DPAD_ALL_MASK =
        PadButtons.D_UP or PadButtons.D_DOWN or PadButtons.D_LEFT or PadButtons.D_RIGHT
}

enum class TriggerMode {
    BUTTON,
    SLIDER,
}

enum class TriggerTarget {
    LEFT,
    RIGHT,
}

enum class SliderAxis {
    VERTICAL_UP,
    VERTICAL_DOWN,
    HORIZONTAL_RIGHT,
    HORIZONTAL_LEFT,
}

data class TriggerSpec(
    val target: TriggerTarget,
    val mode: TriggerMode = TriggerMode.BUTTON,
    val axis: SliderAxis = SliderAxis.VERTICAL_DOWN,
    val deadzone: Float = 0f,
    val sticky: Boolean = false,
    val hairTriggerThreshold: Float = 1.0f,
)

object TriggerMath {
    fun computeButton(pressed: Boolean): Int = if (pressed) 255 else 0

    fun computeSlider(
        x: Float,
        y: Float,
        zone: RectZone,
        axis: SliderAxis,
        deadzone: Float = 0f,
        hairTriggerThreshold: Float = 1.0f,
    ): Int {
        if (!x.isFinite() || !y.isFinite() || zone.width <= 0f || zone.height <= 0f) return 0
        val raw = when (axis) {
            SliderAxis.VERTICAL_DOWN -> (y - zone.top) / zone.height
            SliderAxis.VERTICAL_UP -> (zone.bottom - y) / zone.height
            SliderAxis.HORIZONTAL_RIGHT -> (x - zone.left) / zone.width
            SliderAxis.HORIZONTAL_LEFT -> (zone.right - x) / zone.width
        }
        if (!raw.isFinite()) return 0
        val clamped = raw.coerceIn(0f, 1f)
        val dz = if (deadzone.isFinite()) deadzone.coerceIn(0f, 0.99f) else 0f
        val threshold = if (hairTriggerThreshold.isFinite()) hairTriggerThreshold.coerceIn(0f, 1f) else 1f
        if (threshold <= dz || clamped <= dz) return 0
        if (clamped >= threshold) return 255
        val rescaled = (clamped - dz) / (threshold - dz)
        return (rescaled * 255f).roundToInt().coerceIn(0, 255)
    }

    fun compute(spec: TriggerSpec, x: Float, y: Float, zone: RectZone, pressed: Boolean): Int {
        if (!pressed) return 0
        return when (spec.mode) {
            TriggerMode.BUTTON -> 255
            TriggerMode.SLIDER -> computeSlider(x, y, zone, spec.axis, spec.deadzone, spec.hairTriggerThreshold)
        }
    }
}
