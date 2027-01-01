package io.github.adyan5786.phantompad.core.input

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

enum class StickOriginMode {
    RELATIVE,
    FIXED,
    FLOATING,
}

enum class ResponseCurveType {
    LINEAR,
    EXPO,
}

data class ResponseCurve(
    val type: ResponseCurveType = ResponseCurveType.LINEAR,
    val param: Float = 1f,
) {
    fun evaluate(t: Float): Float {
        if (!t.isFinite() || t <= 0f) return 0f
        val clampedT = if (t >= 1f) 1f else t
        return when (type) {
            ResponseCurveType.LINEAR -> clampedT
            ResponseCurveType.EXPO -> {
                val p = if (param.isFinite()) param.coerceIn(MIN_EXPO_PARAM, MAX_EXPO_PARAM) else 1f
                if (p == 1f) clampedT else clampedT.toDouble().pow(p.toDouble()).toFloat().coerceIn(0f, 1f)
            }
        }
    }

    companion object {
        const val MIN_EXPO_PARAM = 0.05f
        const val MAX_EXPO_PARAM = 10f
        val LINEAR = ResponseCurve(ResponseCurveType.LINEAR, 1f)

        fun expo(param: Float): ResponseCurve = ResponseCurve(ResponseCurveType.EXPO, param)
    }
}

enum class StickTarget {
    LEFT,
    RIGHT,
}

enum class StickDeadzoneShape {
    RADIAL,
    AXIAL,
}

data class StickSpec(
    val baseCx: Float,
    val baseCy: Float,
    val baseRadius: Float,
    val touchZone: RectZone = defaultTouchZone(baseCx, baseCy, baseRadius),
    val originMode: StickOriginMode = StickOriginMode.RELATIVE,
    val travelRadius: Float = baseRadius,
    val deadzone: Float = StickMath.DEFAULT_DEADZONE,
    val curve: ResponseCurve = ResponseCurve.LINEAR,
    val deadzoneShape: StickDeadzoneShape = StickDeadzoneShape.RADIAL,
    val outerDeadzone: Float = 0f,
) {
    companion object {
        const val DEFAULT_ZONE_SCALE = 2f
        const val FIXED_STICK_HIT_SCALE = 1.40f

        fun fixedHitZone(
            baseCx: Float,
            baseCy: Float,
            baseRadius: Float,
            bounds: RectZone? = null,
        ): RectZone {
            val r = if (baseRadius.isFinite() && baseRadius > 0f) baseRadius else 0f
            val half = r * FIXED_STICK_HIT_SCALE
            val left = baseCx - half
            val top = baseCy - half
            val right = baseCx + half
            val bottom = baseCy + half
            return if (bounds != null && bounds.width > 0f && bounds.height > 0f) {
                RectZone(
                    left = left.coerceIn(bounds.left, bounds.right),
                    top = top.coerceIn(bounds.top, bounds.bottom),
                    right = right.coerceIn(bounds.left, bounds.right),
                    bottom = bottom.coerceIn(bounds.top, bounds.bottom),
                )
            } else {
                RectZone(left, top, right, bottom)
            }
        }

        fun defaultHitShape(spec: StickSpec): HitShape =
            if (spec.originMode == StickOriginMode.FIXED) {
                fixedHitZone(spec.baseCx, spec.baseCy, spec.baseRadius)
            } else {
                spec.touchZone
            }

        fun defaultTouchZone(baseCx: Float, baseCy: Float, baseRadius: Float, scale: Float = DEFAULT_ZONE_SCALE): RectZone {
            val r = if (baseRadius.isFinite() && baseRadius > 0f) baseRadius else 0f
            val s = if (scale.isFinite() && scale > 0f) scale else DEFAULT_ZONE_SCALE
            val size = r * 2f * s
            return RectZone.fromCenter(baseCx, baseCy, size, size)
        }
    }
}

data class StickSample(
    var x: Short,
    var y: Short,
    var visualBaseCx: Float,
    var visualBaseCy: Float,
    var engaged: Boolean,
)

/**
 * Pure, zero-allocation stick math:
 * - Screen +Y down -> XInput +Y up
 * - Radial deadzone with rescale so output starts at 0
 * - Circular outer clamp at travelRadius
 * - Linear/expo response curve
 * - Symmetric away-from-zero Short rounding in [-32767, 32767]
 */
object StickMath {
    const val DEFAULT_DEADZONE: Float = 0.10f
    const val MAX_OUTER_DEADZONE: Float = 0.5f
    private const val MAX_DEADZONE: Float = 0.99f
    private const val MAX_AXIS: Int = 32767

    fun originX(spec: StickSpec, downX: Float): Float =
        if (spec.originMode == StickOriginMode.FIXED || !downX.isFinite()) spec.baseCx else downX

    fun originY(spec: StickSpec, downY: Float): Float =
        if (spec.originMode == StickOriginMode.FIXED || !downY.isFinite()) spec.baseCy else downY

    fun visualBaseX(spec: StickSpec, downX: Float, engaged: Boolean): Float =
        if (engaged && spec.originMode == StickOriginMode.FLOATING && downX.isFinite()) downX else spec.baseCx

    fun visualBaseY(spec: StickSpec, downY: Float, engaged: Boolean): Float =
        if (engaged && spec.originMode == StickOriginMode.FLOATING && downY.isFinite()) downY else spec.baseCy

    fun computePackedFromDelta(
        dx: Float,
        dy: Float,
        travelRadius: Float,
        deadzone: Float = DEFAULT_DEADZONE,
        curve: ResponseCurve = ResponseCurve.LINEAR,
        deadzoneShape: StickDeadzoneShape = StickDeadzoneShape.RADIAL,
        outerDeadzone: Float = 0f,
    ): Long {
        if (!dx.isFinite() || !dy.isFinite() || !travelRadius.isFinite() || travelRadius <= 0f) return 0L
        val dz = if (deadzone.isFinite()) deadzone.coerceIn(0f, MAX_DEADZONE) else 0f
        val outerDz = if (outerDeadzone.isFinite()) outerDeadzone.coerceIn(0f, MAX_OUTER_DEADZONE) else 0f

        val rawX = dx / travelRadius
        val rawY = -dy / travelRadius

        if (deadzoneShape == StickDeadzoneShape.AXIAL) {
            val effectiveOuter = 1f - outerDz
            if (effectiveOuter <= dz) return 0L
            val ax = axialRescale(rawX, dz, effectiveOuter, curve)
            val ay = axialRescale(rawY, dz, effectiveOuter, curve)
            if (ax == 0f && ay == 0f) return 0L
            val outMag = hypot(ax.toDouble(), ay.toDouble()).toFloat()
            val finalX: Float
            val finalY: Float
            if (outMag > 1f) {
                finalX = ax / outMag
                finalY = ay / outMag
            } else {
                finalX = ax
                finalY = ay
            }
            return pack(
                roundSymmetric(finalX * MAX_AXIS.toFloat()),
                roundSymmetric(finalY * MAX_AXIS.toFloat()),
            )
        }

        val mag = hypot(rawX.toDouble(), rawY.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= dz || mag == 0f) return 0L

        val rescaled: Float
        if (outerDz == 0f) {
            val clampedMag = if (mag > 1f) 1f else mag
            rescaled = (clampedMag - dz) / (1f - dz)
        } else {
            val effectiveOuter = 1f - outerDz
            if (effectiveOuter <= dz) return 0L
            val clampedMag = if (mag > effectiveOuter) effectiveOuter else mag
            rescaled = (clampedMag - dz) / (effectiveOuter - dz)
        }
        val curved = curve.evaluate(rescaled)
        if (curved <= 0f) return 0L

        val scale = curved / mag
        val outX = roundSymmetric(rawX * scale * MAX_AXIS.toFloat())
        val outY = roundSymmetric(rawY * scale * MAX_AXIS.toFloat())
        return pack(outX, outY)
    }

    private fun axialRescale(raw: Float, dz: Float, effectiveOuter: Float, curve: ResponseCurve): Float {
        val a = abs(raw)
        if (!a.isFinite() || a <= dz) return 0f
        val clamped = if (a > effectiveOuter) effectiveOuter else a
        val rescaled = (clamped - dz) / (effectiveOuter - dz)
        val curved = curve.evaluate(rescaled)
        if (curved <= 0f) return 0f
        return if (raw < 0f) -curved else curved
    }

    fun computePacked(
        spec: StickSpec,
        downX: Float,
        downY: Float,
        currentX: Float,
        currentY: Float,
    ): Long {
        if (!currentX.isFinite() || !currentY.isFinite()) return 0L
        val ox = originX(spec, downX)
        val oy = originY(spec, downY)
        if (!ox.isFinite() || !oy.isFinite()) return 0L
        return computePackedFromDelta(
            dx = currentX - ox,
            dy = currentY - oy,
            travelRadius = spec.travelRadius,
            deadzone = spec.deadzone,
            curve = spec.curve,
            deadzoneShape = spec.deadzoneShape,
            outerDeadzone = spec.outerDeadzone,
        )
    }

    fun computeSample(
        spec: StickSpec,
        downX: Float,
        downY: Float,
        currentX: Float,
        currentY: Float,
        engaged: Boolean,
    ): StickSample = computeSampleInto(
        spec = spec,
        downX = downX,
        downY = downY,
        currentX = currentX,
        currentY = currentY,
        engaged = engaged,
        out = StickSample(0, 0, 0f, 0f, false),
    )

    fun computeSampleInto(
        spec: StickSpec,
        downX: Float,
        downY: Float,
        currentX: Float,
        currentY: Float,
        engaged: Boolean,
        out: StickSample,
    ): StickSample {
        if (!engaged) {
            out.x = 0
            out.y = 0
            out.visualBaseCx = spec.baseCx
            out.visualBaseCy = spec.baseCy
            out.engaged = false
            return out
        }
        val packed = computePacked(spec, downX, downY, currentX, currentY)
        out.x = unpackX(packed)
        out.y = unpackY(packed)
        out.visualBaseCx = visualBaseX(spec, downX, true)
        out.visualBaseCy = visualBaseY(spec, downY, true)
        out.engaged = true
        return out
    }

    fun pack(x: Short, y: Short): Long =
        (x.toInt() and 0xFFFF).toLong() or ((y.toInt() and 0xFFFF).toLong() shl 16)

    fun unpackX(packed: Long): Short = packed.toInt().toShort()

    fun unpackY(packed: Long): Short = (packed ushr 16).toInt().toShort()

    private fun roundSymmetric(value: Float): Short {
        if (!value.isFinite() || value == 0f) return 0
        val mag = abs(value).roundToInt().coerceIn(0, MAX_AXIS)
        return (if (value < 0f) -mag else mag).toShort()
    }
}
