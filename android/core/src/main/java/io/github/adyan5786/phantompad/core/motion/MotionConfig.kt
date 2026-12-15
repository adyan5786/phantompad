package io.github.adyan5786.phantompad.core.motion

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

/**
 * Per-layout motion configuration matching the layout schema fields.
 */
data class MotionConfig(
    val gyroMode: GyroMode = GyroMode.OFF,
    val sensitivityX: Float = 1.0f,
    val sensitivityY: Float = 1.0f,
    val deadzone: Float = 0.0f,
    val smoothing: Float = 0.0f,
    val yawSpace: YawSpace = YawSpace.GRAVITY,
    val tiltEnabled: Boolean = false,
    val tiltRangeDegrees: Float = 45.0f,
    val tiltAxis: TiltAxis = TiltAxis.ROLL,
) {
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
    }

    fun needsMotion(): Boolean = gyroMode != GyroMode.OFF || tiltEnabled

    companion object {
        val OFF = MotionConfig()
    }
}
