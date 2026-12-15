package io.github.adyan5786.phantompad.core.motion

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class GyroBias(
    val bx: Float = 0f,
    val by: Float = 0f,
    val bz: Float = 0f,
    val calibratedAtMs: Long = 0L,
) {
    init {
        require(bx.isFinite() && by.isFinite() && bz.isFinite()) {
            "GyroBias components must be finite: ($bx, $by, $bz)"
        }
    }

    companion object {
        val ZERO = GyroBias()
    }
}

sealed class GyroCalibrationResult {
    data object Idle : GyroCalibrationResult()
    data class Running(val elapsedNs: Long, val targetNs: Long, val sampleCount: Int) : GyroCalibrationResult() {
        val progress: Float
            get() = if (targetNs <= 0L) 1f else (elapsedNs.toFloat() / targetNs.toFloat()).coerceIn(0f, 1f)
    }
    data class Accepted(val bias: GyroBias, val sampleCount: Int, val maxSpreadRadPerSec: Float) : GyroCalibrationResult()
    data class Rejected(val reason: RejectionReason) : GyroCalibrationResult()

    enum class RejectionReason {
        MOVEMENT_DETECTED,
        EXCESSIVE_RATE,
        NON_FINITE_SAMPLE,
        INSUFFICIENT_SAMPLES,
    }
}

/**
 * Zero-allocation gyro bias calibrator. Collects samples over [durationNs] (default 3 s)
 * and rejects if any sample is non-finite, exceeds [maxRateRadPerSec], or shows movement
 * (peak-to-peak spread > [maxSpreadRadPerSec]).
 */
class GyroBiasCalibrator(
    val durationNs: Long = DEFAULT_DURATION_NS,
    val minSamples: Int = DEFAULT_MIN_SAMPLES,
    val maxRateRadPerSec: Float = DEFAULT_MAX_RATE_RAD_PER_SEC,
    val maxSpreadRadPerSec: Float = DEFAULT_MAX_SPREAD_RAD_PER_SEC,
) {
    private var active: Boolean = false
    private var startNs: Long = 0L
    private var hasStartNs: Boolean = false
    private var sampleCount: Int = 0

    private var sumX: Double = 0.0
    private var sumY: Double = 0.0
    private var sumZ: Double = 0.0

    private var minX: Float = Float.POSITIVE_INFINITY
    private var maxX: Float = Float.NEGATIVE_INFINITY
    private var minY: Float = Float.POSITIVE_INFINITY
    private var maxY: Float = Float.NEGATIVE_INFINITY
    private var minZ: Float = Float.POSITIVE_INFINITY
    private var maxZ: Float = Float.NEGATIVE_INFINITY

    private enum class Phase { IDLE, RUNNING, ACCEPTED, REJECTED }

    private var phase: Phase = Phase.IDLE
    private var lastElapsedNs: Long = 0L
    private var lastSampleCount: Int = 0
    private var terminalResult: GyroCalibrationResult? = null

    val state: GyroCalibrationResult
        get() = when (phase) {
            Phase.IDLE -> GyroCalibrationResult.Idle
            Phase.RUNNING -> GyroCalibrationResult.Running(lastElapsedNs, durationNs, lastSampleCount)
            Phase.ACCEPTED, Phase.REJECTED -> terminalResult ?: GyroCalibrationResult.Idle
        }

    val isRunning: Boolean
        get() = active

    fun start() {
        resetAccumulators()
        active = true
        lastElapsedNs = 0L
        lastSampleCount = 0
        terminalResult = null
        phase = Phase.RUNNING
    }

    fun cancel() {
        active = false
        resetAccumulators()
        lastElapsedNs = 0L
        lastSampleCount = 0
        terminalResult = null
        phase = Phase.IDLE
    }

    /**
     * Feeds one gyro sample in rad/s with monotonic [timestampNs].
     * Returns true when calibration transitions to [GyroCalibrationResult.Accepted]
     * or [GyroCalibrationResult.Rejected].
     */
    fun onSample(
        rxRadPerSec: Float,
        ryRadPerSec: Float,
        rzRadPerSec: Float,
        timestampNs: Long,
        wallClockMs: Long = 0L,
    ): Boolean {
        if (!active) return false
        if (!rxRadPerSec.isFinite() || !ryRadPerSec.isFinite() || !rzRadPerSec.isFinite()) {
            return reject(GyroCalibrationResult.RejectionReason.NON_FINITE_SAMPLE)
        }
        if (abs(rxRadPerSec) > maxRateRadPerSec ||
            abs(ryRadPerSec) > maxRateRadPerSec ||
            abs(rzRadPerSec) > maxRateRadPerSec
        ) {
            return reject(GyroCalibrationResult.RejectionReason.EXCESSIVE_RATE)
        }

        if (!hasStartNs) {
            startNs = timestampNs
            hasStartNs = true
        }
        val elapsedNs = (timestampNs - startNs).coerceAtLeast(0L)

        minX = min(minX, rxRadPerSec)
        maxX = max(maxX, rxRadPerSec)
        minY = min(minY, ryRadPerSec)
        maxY = max(maxY, ryRadPerSec)
        minZ = min(minZ, rzRadPerSec)
        maxZ = max(maxZ, rzRadPerSec)

        val spread = max(maxX - minX, max(maxY - minY, maxZ - minZ))
        if (spread > maxSpreadRadPerSec) {
            return reject(GyroCalibrationResult.RejectionReason.MOVEMENT_DETECTED)
        }

        sumX += rxRadPerSec.toDouble()
        sumY += ryRadPerSec.toDouble()
        sumZ += rzRadPerSec.toDouble()
        sampleCount++

        if (elapsedNs >= durationNs) {
            if (sampleCount < minSamples) {
                return reject(GyroCalibrationResult.RejectionReason.INSUFFICIENT_SAMPLES)
            }
            val inv = 1.0 / sampleCount.toDouble()
            val bias = GyroBias(
                bx = (sumX * inv).toFloat(),
                by = (sumY * inv).toFloat(),
                bz = (sumZ * inv).toFloat(),
                calibratedAtMs = wallClockMs,
            )
            val count = sampleCount
            active = false
            resetAccumulators()
            lastElapsedNs = elapsedNs
            lastSampleCount = count
            terminalResult = GyroCalibrationResult.Accepted(bias, count, spread)
            phase = Phase.ACCEPTED
            return true
        }

        lastElapsedNs = elapsedNs
        lastSampleCount = sampleCount
        return false
    }

    private fun reject(reason: GyroCalibrationResult.RejectionReason): Boolean {
        active = false
        resetAccumulators()
        terminalResult = GyroCalibrationResult.Rejected(reason)
        phase = Phase.REJECTED
        return true
    }

    private fun resetAccumulators() {
        startNs = 0L
        hasStartNs = false
        sampleCount = 0
        sumX = 0.0
        sumY = 0.0
        sumZ = 0.0
        minX = Float.POSITIVE_INFINITY
        maxX = Float.NEGATIVE_INFINITY
        minY = Float.POSITIVE_INFINITY
        maxY = Float.NEGATIVE_INFINITY
        minZ = Float.POSITIVE_INFINITY
        maxZ = Float.NEGATIVE_INFINITY
    }

    companion object {
        const val DEFAULT_DURATION_NS: Long = 3_000_000_000L
        const val DEFAULT_MIN_SAMPLES: Int = 30
        const val DEFAULT_MAX_RATE_RAD_PER_SEC: Float = 0.20f
        const val DEFAULT_MAX_SPREAD_RAD_PER_SEC: Float = 0.06f
    }
}
