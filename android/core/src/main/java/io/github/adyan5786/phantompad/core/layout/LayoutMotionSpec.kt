package io.github.adyan5786.phantompad.core.layout

import io.github.adyan5786.phantompad.core.motion.GyroMode
import io.github.adyan5786.phantompad.core.motion.MotionConfig
import io.github.adyan5786.phantompad.core.motion.MotionOutput
import io.github.adyan5786.phantompad.core.motion.TiltAxis
import io.github.adyan5786.phantompad.core.motion.TiltOutputAxis
import io.github.adyan5786.phantompad.core.motion.YawSpace
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Serializes ONLY the 17 user-facing MotionConfig fields.
 * Derived filter parameters (filterParams, tiltFilterParams) are intentionally omitted.
 */
@Serializable
data class LayoutMotionConfig(
    val gyroMode: GyroMode = GyroMode.OFF,
    val sensitivityX: Float = 1.0f,
    val sensitivityY: Float = 1.0f,
    val deadzone: Float = 0.02f,
    val smoothing: Float = 0.25f,
    val yawSpace: YawSpace = YawSpace.GRAVITY,
    val tiltEnabled: Boolean = false,
    val tiltRangeDegrees: Float = 45.0f,
    val tiltAxis: TiltAxis = TiltAxis.ROLL,
    val tiltTargetAxis: TiltOutputAxis = TiltOutputAxis.LEFT_X,
    val tiltCenterDegrees: Float = 0.0f,
    val tiltDeadzone: Float = 0.0f,
    val accelerationCurve: ResponseCurveSpec = ResponseCurveSpec(),
    val tiltCurve: ResponseCurveSpec? = null,
    val tiltSmoothing: Float? = null,
    val fullScaleRadPerSec: Float = 2.5f,
    val motionOutput: MotionOutput = MotionOutput.STICK,
) {
    fun toMotionConfig(): MotionConfig = MotionConfig(
        gyroMode = gyroMode,
        sensitivityX = sensitivityX,
        sensitivityY = sensitivityY,
        deadzone = deadzone,
        smoothing = smoothing,
        yawSpace = yawSpace,
        tiltEnabled = tiltEnabled,
        tiltRangeDegrees = tiltRangeDegrees,
        tiltAxis = tiltAxis,
        fullScaleRadPerSec = fullScaleRadPerSec,
        accelerationCurve = accelerationCurve.toResponseCurve(),
        tiltTargetAxis = tiltTargetAxis,
        tiltCenterDegrees = tiltCenterDegrees,
        tiltDeadzone = tiltDeadzone,
        tiltCurve = tiltCurve?.toResponseCurve(),
        tiltSmoothing = tiltSmoothing,
        motionOutput = motionOutput,
    )

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun encodeJson(config: LayoutMotionConfig): String =
            json.encodeToString(serializer(), config)

        fun decodeJson(raw: String?): LayoutMotionConfig? {
            if (raw.isNullOrBlank()) return null
            return runCatching { json.decodeFromString(serializer(), raw) }.getOrNull()
        }

        fun fromMotionConfig(config: MotionConfig): LayoutMotionConfig = LayoutMotionConfig(
            gyroMode = config.gyroMode,
            sensitivityX = config.sensitivityX,
            sensitivityY = config.sensitivityY,
            deadzone = config.deadzone,
            smoothing = config.smoothing,
            yawSpace = config.yawSpace,
            tiltEnabled = config.tiltEnabled,
            tiltRangeDegrees = config.tiltRangeDegrees,
            tiltAxis = config.tiltAxis,
            tiltTargetAxis = config.tiltTargetAxis,
            tiltCenterDegrees = config.tiltCenterDegrees,
            tiltDeadzone = config.tiltDeadzone,
            accelerationCurve = ResponseCurveSpec.fromResponseCurve(config.accelerationCurve),
            tiltCurve = config.tiltCurve?.let { ResponseCurveSpec.fromResponseCurve(it) },
            tiltSmoothing = config.tiltSmoothing,
            fullScaleRadPerSec = config.fullScaleRadPerSec,
            motionOutput = config.motionOutput,
        )
    }
}
