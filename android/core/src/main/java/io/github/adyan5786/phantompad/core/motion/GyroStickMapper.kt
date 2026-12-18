package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.input.StickMath
import io.github.adyan5786.phantompad.core.pad.PadState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure, zero-allocation gyro-to-right-stick mapper driven by [MotionConfig].
 */
class GyroStickMapper(
    initialConfig: MotionConfig = MotionConfig.OFF,
    initialRotation: LandscapeRotation = LandscapeRotation.ROTATION_90,
) : MotionSampleListener {

    private val yawFilter = OneEuroFilter()
    private val pitchFilter = OneEuroFilter()

    private var gxHat: Float = fallbackGx(initialRotation)
    private var gyHat: Float = 0f
    private var gzHat: Float = 0f
    private var hasExplicitGravity: Boolean = false
    private var hasGravitySample: Boolean = false

    private var biasX: Float = 0f
    private var biasY: Float = 0f
    private var biasZ: Float = 0f

    var bias: GyroBias = GyroBias.ZERO
        set(value) {
            field = value
            biasX = value.bx
            biasY = value.by
            biasZ = value.bz
        }

    var config: MotionConfig = initialConfig
        set(value) {
            val prevMode = field.gyroMode
            field = value
            if (value.gyroMode != GyroMode.HOLD) {
                holdPressed = false
            }
            if (value.gyroMode == GyroMode.OFF || (prevMode != value.gyroMode && !isGyroEnabled)) {
                recenter()
            } else if (!isGyroEnabled) {
                recenter()
            }
        }

    var rotation: LandscapeRotation = initialRotation
        set(value) {
            field = value
            if (!hasGravitySample) {
                gxHat = fallbackGx(value)
                gyHat = 0f
                gzHat = 0f
            }
        }

    @Volatile
    var hasGyroWidget: Boolean = true

    var holdPressed: Boolean = false
        private set

    var toggledOn: Boolean = false
        private set

    val isGyroEnabled: Boolean
        get() = when (config.gyroMode) {
            GyroMode.OFF -> false
            GyroMode.ALWAYS -> true
            GyroMode.HOLD -> if (!hasGyroWidget) true else holdPressed
            GyroMode.TOGGLE -> if (!hasGyroWidget) true else toggledOn
        }

    var rightX: Short = 0
        private set

    var rightY: Short = 0
        private set

    fun setHoldPressed(pressed: Boolean): Boolean {
        if (holdPressed == pressed) return isGyroEnabled
        holdPressed = pressed
        if (config.gyroMode == GyroMode.HOLD && !pressed) {
            recenter()
        }
        return isGyroEnabled
    }

    fun onTogglePressed(): Boolean {
        if (config.gyroMode != GyroMode.TOGGLE) return isGyroEnabled
        toggledOn = !toggledOn
        if (!toggledOn) {
            recenter()
        }
        return isGyroEnabled
    }

    fun setToggledOn(enabled: Boolean): Boolean {
        if (toggledOn == enabled) return isGyroEnabled
        toggledOn = enabled
        if (config.gyroMode == GyroMode.TOGGLE && !enabled) {
            recenter()
        }
        return isGyroEnabled
    }

    fun recenter() {
        rightX = 0
        rightY = 0
        yawFilter.reset()
        pitchFilter.reset()
    }

    fun reset() {
        holdPressed = false
        toggledOn = false
        hasExplicitGravity = false
        hasGravitySample = false
        gxHat = fallbackGx(rotation)
        gyHat = 0f
        gzHat = 0f
        recenter()
    }

    override fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        if (!gx.isFinite() || !gy.isFinite() || !gz.isFinite()) return
        val normSq = gx * gx + gy * gy + gz * gz
        if (normSq > MIN_GRAVITY_NORM_SQ) {
            val invNorm = 1f / sqrt(normSq)
            gxHat = gx * invNorm
            gyHat = gy * invNorm
            gzHat = gz * invNorm
            hasExplicitGravity = true
            hasGravitySample = true
        }
    }

    override fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
        if (hasExplicitGravity) return
        if (!qx.isFinite() || !qy.isFinite() || !qz.isFinite() || !qw.isFinite()) return
        val vx = 2f * (qx * qz - qy * qw)
        val vy = 2f * (qy * qz + qx * qw)
        val vz = 1f - 2f * (qx * qx + qy * qy)
        val normSq = vx * vx + vy * vy + vz * vz
        if (normSq > MIN_GRAVITY_NORM_SQ) {
            val invNorm = 1f / sqrt(normSq)
            gxHat = vx * invNorm
            gyHat = vy * invNorm
            gzHat = vz * invNorm
            hasGravitySample = true
        }
    }

    override fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {
        if (!isGyroEnabled) return
        if (!rxRadPerSec.isFinite() || !ryRadPerSec.isFinite() || !rzRadPerSec.isFinite()) {
            recenter()
            return
        }

        val cx = rxRadPerSec - biasX
        val cy = ryRadPerSec - biasY
        val cz = rzRadPerSec - biasZ

        val isRot90 = rotation == LandscapeRotation.ROTATION_90
        val rawPitch = if (isRot90) -cy else cy
        val rawYaw = if (config.yawSpace == YawSpace.LOCAL) {
            if (isRot90) -cx else cx
        } else {
            -(cx * gxHat + cy * gyHat + cz * gzHat)
        }

        val filterParams = config.effectiveFilterParams()
        val filtYaw = if (filterParams != null) yawFilter.filter(rawYaw, timestampNs, filterParams) else rawYaw
        val filtPitch = if (filterParams != null) pitchFilter.filter(rawPitch, timestampNs, filterParams) else rawPitch

        val mag = hypot(filtYaw.toDouble(), filtPitch.toDouble()).toFloat()
        val dz = config.deadzone
        if (!mag.isFinite() || mag <= dz || mag == 0f) {
            rightX = 0
            rightY = 0
            return
        }

        val dzScale = (mag - dz) / mag
        val effYaw = filtYaw * dzScale
        val effPitch = filtPitch * dzScale

        val fullScale = config.fullScaleRadPerSec
        val sx = effYaw * config.sensitivityX / fullScale
        val sy = effPitch * config.sensitivityY / fullScale

        val m = hypot(sx.toDouble(), sy.toDouble()).toFloat()
        if (!m.isFinite() || m <= 0f) {
            rightX = 0
            rightY = 0
            return
        }
        val clampedM = if (m > 1f) 1f else m
        val curvedM = config.accelerationCurve.evaluate(clampedM)
        if (curvedM <= 0f) {
            rightX = 0
            rightY = 0
            return
        }
        val outScale = curvedM / m
        rightX = roundSymmetric(sx * outScale * MAX_AXIS_FLOAT)
        rightY = roundSymmetric(sy * outScale * MAX_AXIS_FLOAT)
    }

    fun combineRightStickPacked(touchRightX: Short, touchRightY: Short): Long {
        if (!isGyroEnabled) return StickMath.pack(touchRightX, touchRightY)
        val gx = rightX
        val gy = rightY
        if (gx == 0.toShort() && gy == 0.toShort()) {
            return StickMath.pack(touchRightX, touchRightY)
        }
        if (touchRightX == 0.toShort() && touchRightY == 0.toShort()) {
            return StickMath.pack(gx, gy)
        }
        val cx = (touchRightX.toInt() + gx.toInt()) / MAX_AXIS_FLOAT
        val cy = (touchRightY.toInt() + gy.toInt()) / MAX_AXIS_FLOAT
        val mag = hypot(cx.toDouble(), cy.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= 0f) return 0L
        val scale = if (mag > 1f) 1f / mag else 1f
        val outX = roundSymmetric(cx * scale * MAX_AXIS_FLOAT)
        val outY = roundSymmetric(cy * scale * MAX_AXIS_FLOAT)
        return StickMath.pack(outX, outY)
    }

    fun applyToPadState(state: PadState): PadState {
        if (!isGyroEnabled) return state
        val packed = combineRightStickPacked(state.rightX, state.rightY)
        return state.copy(
            rightX = StickMath.unpackX(packed),
            rightY = StickMath.unpackY(packed),
        )
    }

    private companion object {
        const val MIN_GRAVITY_NORM_SQ = 1e-6f
        const val MAX_AXIS = 32767
        const val MAX_AXIS_FLOAT = 32767f

        fun fallbackGx(rotation: LandscapeRotation): Float =
            if (rotation == LandscapeRotation.ROTATION_90) 1f else -1f

        fun roundSymmetric(value: Float): Short {
            if (!value.isFinite() || value == 0f) return 0
            val mag = abs(value).roundToInt().coerceIn(0, MAX_AXIS)
            return (if (value < 0f) -mag else mag).toShort()
        }
    }
}
