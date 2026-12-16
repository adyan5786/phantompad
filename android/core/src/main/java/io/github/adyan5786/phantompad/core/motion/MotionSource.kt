package io.github.adyan5786.phantompad.core.motion

import java.io.Closeable

enum class MotionSensorKind {
    GYROSCOPE,
    GAME_ROTATION_VECTOR,
    GRAVITY,
    ACCELEROMETER,
}

/**
 * Zero-allocation listener for motion sensor samples with monotonic nanosecond timestamps.
 */
interface MotionSampleListener {
    fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {}
    fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {}
    fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {}
    fun onAccel(axMps2: Float, ayMps2: Float, azMps2: Float, timestampNs: Long) {}
}

/**
 * Zero-allocation fan-out listener forwarding motion samples to two listeners.
 */
class CompositeMotionListener(
    private val first: MotionSampleListener,
    private val second: MotionSampleListener,
) : MotionSampleListener {
    override fun onGyro(rxRadPerSec: Float, ryRadPerSec: Float, rzRadPerSec: Float, timestampNs: Long) {
        first.onGyro(rxRadPerSec, ryRadPerSec, rzRadPerSec, timestampNs)
        second.onGyro(rxRadPerSec, ryRadPerSec, rzRadPerSec, timestampNs)
    }

    override fun onGameRotationVector(qx: Float, qy: Float, qz: Float, qw: Float, timestampNs: Long) {
        first.onGameRotationVector(qx, qy, qz, qw, timestampNs)
        second.onGameRotationVector(qx, qy, qz, qw, timestampNs)
    }

    override fun onGravity(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        first.onGravity(gx, gy, gz, timestampNs)
        second.onGravity(gx, gy, gz, timestampNs)
    }

    override fun onAccel(axMps2: Float, ayMps2: Float, azMps2: Float, timestampNs: Long) {
        first.onAccel(axMps2, ayMps2, azMps2, timestampNs)
        second.onAccel(axMps2, ayMps2, azMps2, timestampNs)
    }
}

/**
 * Hardware or fake motion sensor source.
 */
interface MotionSource : Closeable {
    val isRegistered: Boolean
    val availableSensors: Set<MotionSensorKind>

    fun register(listener: MotionSampleListener, includeAccelerometer: Boolean = false): Boolean
    fun unregister()

    companion object {
        const val SAMPLING_PERIOD_US: Int = 8_000
        const val MAX_REPORT_LATENCY_US: Int = 0
    }
}
