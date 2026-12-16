package io.github.adyan5786.phantompad.core.motion

import io.github.adyan5786.phantompad.core.input.ResponseCurve

enum class GyroMode {
    OFF,
    TOGGLE,
    HOLD,
    ALWAYS,
}

enum class YawSpace {
    GRAVITY,
    LOCAL,
}

enum class TiltAxis {
    ROLL,
    PITCH,
}

enum class TiltOutputAxis {
    LEFT_X,
    LEFT_Y,
    RIGHT_X,
    RIGHT_Y,
}

enum class MotionOutput {
    STICK,
    DSU,
}

enum class LandscapeRotation {
    ROTATION_90,
    ROTATION_270;

    companion object {
        fun fromAndroidSurfaceRotation(surfaceRotation: Int): LandscapeRotation =
            when (surfaceRotation) {
                3 -> ROTATION_270
                else -> ROTATION_90
            }
    }
}

/**
 * Exposed parameters for the 1-Euro low-pass filter used to smooth gyro rates.
 */
data class OneEuroFilterParams(
    val minCutoffHz: Float = DEFAULT_MIN_CUTOFF_HZ,
    val beta: Float = DEFAULT_BETA,
    val dCutoffHz: Float = DEFAULT_D_CUTOFF_HZ,
) {
    init {
        require(minCutoffHz.isFinite() && minCutoffHz > 0f) {
            "minCutoffHz must be finite and > 0: $minCutoffHz"
        }
        require(beta.isFinite() && beta >= 0f) {
            "beta must be finite and >= 0: $beta"
        }
        require(dCutoffHz.isFinite() && dCutoffHz > 0f) {
            "dCutoffHz must be finite and > 0: $dCutoffHz"
        }
    }

    companion object {
        const val DEFAULT_MIN_CUTOFF_HZ: Float = 16f
        const val DEFAULT_BETA: Float = 4f
        const val DEFAULT_D_CUTOFF_HZ: Float = 2f

        fun fromSmoothing(smoothing: Float): OneEuroFilterParams? {
            if (!smoothing.isFinite() || smoothing <= 0f) return null
            val s = smoothing.coerceIn(0f, 1f)
            val minCutoffHz = 32f - 22f * s
            return OneEuroFilterParams(
                minCutoffHz = minCutoffHz,
                beta = DEFAULT_BETA,
                dCutoffHz = DEFAULT_D_CUTOFF_HZ,
            )
        }
    }
}

/**
 * Per-layout motion configuration matching the layout schema fields.
 */
data class MotionConfig(
    val gyroMode: GyroMode = GyroMode.OFF,
    val sensitivityX: Float = 1.0f,
    val sensitivityY: Float = 1.0f,
    val deadzone: Float = 0.02f,
    val smoothing: Float = 0.25f,
    val yawSpace: YawSpace = YawSpace.GRAVITY,
    val tiltEnabled: Boolean = false,
    val tiltRangeDegrees: Float = 45.0f,
    val tiltAxis: TiltAxis = TiltAxis.ROLL,
    val fullScaleRadPerSec: Float = 2.5f,
    val filterParams: OneEuroFilterParams? = null,
    val accelerationCurve: ResponseCurve = ResponseCurve.LINEAR,
    val tiltTargetAxis: TiltOutputAxis = TiltOutputAxis.LEFT_X,
    val tiltCenterDegrees: Float = 0.0f,
    val tiltDeadzone: Float = 0.0f,
    val tiltCurve: ResponseCurve? = null,
    val tiltSmoothing: Float? = null,
    val tiltFilterParams: OneEuroFilterParams? = null,
    val motionOutput: MotionOutput = MotionOutput.STICK,
) {
    private val resolvedFilterParams: OneEuroFilterParams? =
        filterParams ?: OneEuroFilterParams.fromSmoothing(smoothing)

    private val resolvedTiltRangeDegrees: Float =
        tiltRangeDegrees.coerceIn(MIN_TILT_RANGE_DEGREES, MAX_TILT_RANGE_DEGREES)

    private val resolvedTiltCurve: ResponseCurve =
        tiltCurve ?: accelerationCurve

    private val resolvedTiltFilterParams: OneEuroFilterParams? =
        tiltFilterParams ?: if (tiltSmoothing != null) {
            OneEuroFilterParams.fromSmoothing(tiltSmoothing)
        } else {
            resolvedFilterParams
        }

    init {
        require(sensitivityX.isFinite() && sensitivityX >= 0f) {
            "sensitivityX must be finite and >= 0: $sensitivityX"
        }
        require(sensitivityY.isFinite() && sensitivityY >= 0f) {
            "sensitivityY must be finite and >= 0: $sensitivityY"
        }
        require(deadzone.isFinite() && deadzone >= 0f) {
            "deadzone must be finite and >= 0: $deadzone"
        }
        require(smoothing.isFinite() && smoothing in 0f..1f) {
            "smoothing must be finite and in 0..1: $smoothing"
        }
        require(tiltRangeDegrees.isFinite() && tiltRangeDegrees > 0f) {
            "tiltRangeDegrees must be finite and > 0: $tiltRangeDegrees"
        }
        require(fullScaleRadPerSec.isFinite() && fullScaleRadPerSec > 0f) {
            "fullScaleRadPerSec must be finite and > 0: $fullScaleRadPerSec"
        }
        require(tiltCenterDegrees.isFinite() && tiltCenterDegrees in -180f..180f) {
            "tiltCenterDegrees must be finite and in -180..180: $tiltCenterDegrees"
        }
        require(tiltDeadzone.isFinite() && tiltDeadzone >= 0f && tiltDeadzone < 1f) {
            "tiltDeadzone must be finite and in [0, 1): $tiltDeadzone"
        }
        require(tiltSmoothing == null || (tiltSmoothing.isFinite() && tiltSmoothing in 0f..1f)) {
            "tiltSmoothing must be null or finite in 0..1: $tiltSmoothing"
        }
    }

    fun effectiveFilterParams(): OneEuroFilterParams? = resolvedFilterParams

    fun effectiveTiltRangeDegrees(): Float = resolvedTiltRangeDegrees

    fun effectiveTiltCurve(): ResponseCurve = resolvedTiltCurve

    fun effectiveTiltFilterParams(): OneEuroFilterParams? = resolvedTiltFilterParams

    fun needsMotion(): Boolean = gyroMode != GyroMode.OFF || (motionOutput == MotionOutput.STICK && tiltEnabled)

    fun needsAccelerometer(): Boolean = needsMotion() && motionOutput == MotionOutput.DSU

    companion object {
        const val MIN_TILT_RANGE_DEGREES: Float = 20.0f
        const val MAX_TILT_RANGE_DEGREES: Float = 90.0f
        val OFF = MotionConfig()
    }
}
