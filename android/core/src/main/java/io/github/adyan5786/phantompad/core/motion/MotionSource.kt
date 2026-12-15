package io.github.adyan5786.phantompad.core.motion

import java.io.Closeable

enum class MotionSensorKind {
    GYROSCOPE,
    GAME_ROTATION_VECTOR,
    GRAVITY,
}

/**
 * Zero-allocation listener for motion sensor samples with monotonic nanosecond timestamps.
 */
interface MotionSampleListener {
    fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {}
    fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {}
    fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {}
}

/**
 * Hardware or fake motion sensor source.
 */
interface MotionSource : Closeable {
    val isRegistered: Boolean
    val availableSensors: Set<MotionSensorKind>

    fun register(listener: MotionSampleListener): Boolean
    fun unregister()

    companion object {
        const val SAMPLING_PERIOD_US: Int = 8_000
        const val MAX_REPORT_LATENCY_US: Int = 0
    }
}
