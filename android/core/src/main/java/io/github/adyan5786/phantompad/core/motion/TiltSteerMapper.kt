package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.input.StickMath
import io.github.adyan5786.phantompad.core.pad.PadState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure, zero-allocation tilt-steering mapper from gravity or rotation vector
 * to a configurable pad axis (left stick X by default).
 */
class TiltSteerMapper(
    initialConfig: MotionConfig = MotionConfig.OFF,
    initialRotation: LandscapeRotation = LandscapeRotation.ROTATION_90,
) : MotionSampleListener {

    private val filter = OneEuroFilter()

    private var gxHat: Float = fallbackGx(initialRotation)
    private var gyHat: Float = 0f
    private var gzHat: Float = 0f
    private var hasExplicitGravity: Boolean = false
    private var hasGravitySample: Boolean = false

    private var hasCalibratedCenter: Boolean = false
    private var calibratedCenterDegrees: Float = 0f

    var config: MotionConfig = initialConfig
        set(value) {
            field = value
            if (!value.tiltEnabled || value.motionOutput != MotionOutput.STICK) {
                recenter()
            }
        }

    var rotation: LandscapeRotation = initialRotation
        set(value) {
            if (field == value) return
            field = value
            if (!hasGravitySample) {
                gxHat = fallbackGx(value)
                gyHat = 0f
                gzHat = 0f
            }
            recenter()
        }

    @Volatile
    var hasTiltWidget: Boolean = false

    @Volatile
    var tiltSwitchIsToggle: Boolean = true

    var holdPressed: Boolean = false
        private set

    var toggledOn: Boolean = true
        private set

    val isTiltEnabled: Boolean
        get() = config.tiltEnabled &&
            config.motionOutput == MotionOutput.STICK &&
            (!hasTiltWidget || (if (tiltSwitchIsToggle) toggledOn else holdPressed))

    fun setHoldPressed(pressed: Boolean): Boolean {
        if (holdPressed == pressed) return isTiltEnabled
        holdPressed = pressed
        if (hasTiltWidget && !tiltSwitchIsToggle && !pressed) {
            recenter()
        }
        return isTiltEnabled
    }

    fun onTogglePressed(): Boolean {
        if (!hasTiltWidget || !tiltSwitchIsToggle) return isTiltEnabled
        toggledOn = !toggledOn
        if (!toggledOn) {
            recenter()
        }
        return isTiltEnabled
    }

    fun setToggledOn(enabled: Boolean): Boolean {
        if (toggledOn == enabled) return isTiltEnabled
        toggledOn = enabled
        if (hasTiltWidget && tiltSwitchIsToggle && !enabled) {
            recenter()
        }
        return isTiltEnabled
    }

    fun resetSwitchState() {
        holdPressed = false
        toggledOn = true
        if (hasTiltWidget && !tiltSwitchIsToggle) {
            recenter()
        }
    }

    var axisValue: Short = 0
        private set

    val leftX: Short
        get() = if (isTiltEnabled && config.tiltTargetAxis == TiltOutputAxis.LEFT_X) axisValue else 0

    val leftY: Short
        get() = if (isTiltEnabled && config.tiltTargetAxis == TiltOutputAxis.LEFT_Y) axisValue else 0

    val rightX: Short
        get() = if (isTiltEnabled && config.tiltTargetAxis == TiltOutputAxis.RIGHT_X) axisValue else 0

    val rightY: Short
        get() = if (isTiltEnabled && config.tiltTargetAxis == TiltOutputAxis.RIGHT_Y) axisValue else 0

    fun effectiveCenterDegrees(): Float =
        if (hasCalibratedCenter) calibratedCenterDegrees else config.tiltCenterDegrees

    fun calibrateCenter(): Float {
        val rawDeg = computeRawDegrees()
        calibratedCenterDegrees = rawDeg
        hasCalibratedCenter = true
        recenter()
        return rawDeg
    }

    fun clearCenterCalibration() {
        hasCalibratedCenter = false
        calibratedCenterDegrees = 0f
        recenter()
    }

    fun recenterHold() {
        if (hasGravitySample) {
            calibrateCenter()
        } else {
            recenter()
        }
    }

    fun recenter() {
        axisValue = 0
        filter.reset()
    }

    fun reset() {
        holdPressed = false
        toggledOn = true
        hasExplicitGravity = false
        hasGravitySample = false
        hasCalibratedCenter = false
        calibratedCenterDegrees = 0f
        gxHat = fallbackGx(rotation)
        gyHat = 0f
        gzHat = 0f
        recenter()
    }

    override fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        if (!gx.isFinite() || !gy.isFinite() || !gz.isFinite()) return
        val normSq = gx * gx + gy * gy + gz * gz
        if (normSq > MIN_VECTOR_NORM_SQ) {
            val invNorm = 1f / sqrt(normSq)
            gxHat = gx * invNorm
            gyHat = gy * invNorm
            gzHat = gz * invNorm
            hasExplicitGravity = true
            hasGravitySample = true
            updateOutput(timestampNs)
        }
    }

    override fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
        if (hasExplicitGravity) return
        if (!qx.isFinite() || !qy.isFinite() || !qz.isFinite() || !qw.isFinite()) return
        val qNormSq = qx * qx + qy * qy + qz * qz + qw * qw
        if (qNormSq <= MIN_VECTOR_NORM_SQ) return
        val invQ = 1f / sqrt(qNormSq)
        val nqx = qx * invQ
        val nqy = qy * invQ
        val nqz = qz * invQ
        val nqw = qw * invQ

        val vx = 2f * (nqx * nqz - nqy * nqw)
        val vy = 2f * (nqy * nqz + nqx * nqw)
        val vz = 1f - 2f * (nqx * nqx + nqy * nqy)
        val vNormSq = vx * vx + vy * vy + vz * vz
        if (vNormSq > MIN_VECTOR_NORM_SQ) {
            val invV = 1f / sqrt(vNormSq)
            gxHat = vx * invV
            gyHat = vy * invV
            gzHat = vz * invV
            hasGravitySample = true
            updateOutput(timestampNs)
        }
    }

    fun onRotationVector(qx: Float, qy: Float, qz: Float, timestampNs: Long) {
        if (!qx.isFinite() || !qy.isFinite() || !qz.isFinite()) return
        val rem = 1f - (qx * qx + qy * qy + qz * qz)
        val qw = if (rem > 0f) sqrt(rem) else 0f
        onGameRotationVector(qx, qy, qz, qw, timestampNs)
    }

    fun combineLeftStickPacked(touchLeftX: Short, touchLeftY: Short): Long =
        combineStickPacked(touchLeftX, touchLeftY, leftX, leftY)

    fun combineRightStickPacked(touchRightX: Short, touchRightY: Short): Long =
        combineStickPacked(touchRightX, touchRightY, rightX, rightY)

    fun applyToPadState(state: PadState): PadState {
        if (!isTiltEnabled) return state
        return when (config.tiltTargetAxis) {
            TiltOutputAxis.LEFT_X, TiltOutputAxis.LEFT_Y -> {
                val packed = combineLeftStickPacked(state.leftX, state.leftY)
                state.copy(
                    leftX = StickMath.unpackX(packed),
                    leftY = StickMath.unpackY(packed),
                )
            }
            TiltOutputAxis.RIGHT_X, TiltOutputAxis.RIGHT_Y -> {
                val packed = combineRightStickPacked(state.rightX, state.rightY)
                state.copy(
                    rightX = StickMath.unpackX(packed),
                    rightY = StickMath.unpackY(packed),
                )
            }
        }
    }

    private fun computeRawDegrees(): Float {
        val isRot90 = rotation == LandscapeRotation.ROTATION_90
        val ux = if (isRot90) -gyHat else gyHat
        val uy = if (isRot90) gxHat else -gxHat
        val uz = gzHat

        return when (config.tiltAxis) {
            TiltAxis.ROLL -> {
                val yz = hypot(uy.toDouble(), uz.toDouble()).toFloat()
                val signedYz = if (uy + uz < 0f) -yz else yz
                Math.toDegrees(atan2(-ux.toDouble(), signedYz.toDouble())).toFloat()
            }
            TiltAxis.PITCH -> {
                Math.toDegrees(atan2(-uy.toDouble(), uz.toDouble())).toFloat()
            }
        }
    }

    private fun updateOutput(timestampNs: Long) {
        if (!isTiltEnabled) {
            axisValue = 0
            return
        }
        val rawDeg = computeRawDegrees()
        val deltaDeg = wrapDegrees180(rawDeg - effectiveCenterDegrees())
        val rawNorm = deltaDeg / config.effectiveTiltRangeDegrees()
        val filterParams = config.effectiveTiltFilterParams()
        val filteredNorm = if (filterParams != null) {
            filter.filter(rawNorm, timestampNs, filterParams)
        } else {
            rawNorm
        }
        if (!filteredNorm.isFinite()) {
            axisValue = 0
            return
        }

        val absNorm = abs(filteredNorm)
        val dz = config.tiltDeadzone
        if (absNorm <= dz || absNorm == 0f) {
            axisValue = 0
            return
        }

        val clampedMag = if (absNorm >= 1f) 1f else absNorm
        val rescaled = ((clampedMag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val curved = config.effectiveTiltCurve().evaluate(rescaled)
        if (curved <= 0f) {
            axisValue = 0
            return
        }

        val signedOut = if (filteredNorm < 0f) -curved else curved
        axisValue = roundSymmetric(signedOut * MAX_AXIS_FLOAT)
    }

    private fun combineStickPacked(touchX: Short, touchY: Short, tiltX: Short, tiltY: Short): Long {
        if (!isTiltEnabled || (tiltX == 0.toShort() && tiltY == 0.toShort())) {
            return StickMath.pack(touchX, touchY)
        }
        if (touchX == 0.toShort() && touchY == 0.toShort()) {
            return StickMath.pack(tiltX, tiltY)
        }
        val cx = (touchX.toInt() + tiltX.toInt()) / MAX_AXIS_FLOAT
        val cy = (touchY.toInt() + tiltY.toInt()) / MAX_AXIS_FLOAT
        val mag = hypot(cx.toDouble(), cy.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= 0f) return 0L
        val scale = if (mag > 1f) 1f / mag else 1f
        val outX = roundSymmetric(cx * scale * MAX_AXIS_FLOAT)
        val outY = roundSymmetric(cy * scale * MAX_AXIS_FLOAT)
        return StickMath.pack(outX, outY)
    }

    private companion object {
        const val MIN_VECTOR_NORM_SQ = 1e-6f
        const val MAX_AXIS = 32767
        const val MAX_AXIS_FLOAT = 32767f

        fun fallbackGx(rotation: LandscapeRotation): Float =
            if (rotation == LandscapeRotation.ROTATION_90) 1f else -1f

        fun wrapDegrees180(deg: Float): Float {
            var d = deg % 360f
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            return d
        }

        fun roundSymmetric(value: Float): Short {
            if (!value.isFinite() || value == 0f) return 0
            val mag = abs(value).roundToInt().coerceIn(0, MAX_AXIS)
            return (if (value < 0f) -mag else mag).toShort()
        }
    }
}
