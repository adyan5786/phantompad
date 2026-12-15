package io.github.adyan5786.phantompad.core.motion

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

sealed class GyroDriftCheckResult {
    data object Idle : GyroDriftCheckResult()
    data class Running(
        val elapsedNs: Long,
        val targetNs: Long,
        val sampleCount: Int,
        val maxObservedStickNorm: Float,
    ) : GyroDriftCheckResult() {
        val progress: Float
            get() = if (targetNs <= 0L) 1f else (elapsedNs.toFloat() / targetNs.toFloat()).coerceIn(0f, 1f)
    }
    data class Passed(val maxStickNorm: Float, val sampleCount: Int) : GyroDriftCheckResult()
    data class Failed(
        val reason: FailureReason,
        val maxStickNorm: Float,
        val sampleCount: Int,
    ) : GyroDriftCheckResult()

    enum class FailureReason {
        DRIFT_EXCEEDED,
        MOVEMENT_DETECTED,
        NON_FINITE_SAMPLE,
        INSUFFICIENT_SAMPLES,
    }
}

/**
 * Zero-allocation 60-second drift self-check. Verifies that while the phone sits still,
 * bias-compensated gyro stick output stays within [epsilonNorm] and raw rates remain stationary.
 */
class GyroDriftSelfCheck(
    val durationNs: Long = DEFAULT_DURATION_NS,
    val epsilonNorm: Float = DEFAULT_EPSILON_NORM,
    val minSamples: Int = DEFAULT_MIN_SAMPLES,
    val maxSpreadRadPerSec: Float = DEFAULT_MAX_SPREAD_RAD_PER_SEC,
) {
    private val probeMapper = GyroStickMapper(
        initialConfig = MotionConfig(
            gyroMode = GyroMode.ALWAYS,
            yawSpace = YawSpace.LOCAL,
            deadzone = 0f,
            smoothing = 0f,
        ),
    )

    private var active: Boolean = false
    private var startNs: Long = 0L
    private var hasStartNs: Boolean = false
    private var sampleCount: Int = 0
    private var maxStickNorm: Float = 0f

    private var minX: Float = Float.POSITIVE_INFINITY
    private var maxX: Float = Float.NEGATIVE_INFINITY
    private var minY: Float = Float.POSITIVE_INFINITY
    private var maxY: Float = Float.NEGATIVE_INFINITY
    private var minZ: Float = Float.POSITIVE_INFINITY
    private var maxZ: Float = Float.NEGATIVE_INFINITY

    private enum class Phase { IDLE, RUNNING, PASSED, FAILED }

    private var phase: Phase = Phase.IDLE
    private var lastElapsedNs: Long = 0L
    private var lastSampleCount: Int = 0
    private var lastMaxStickNorm: Float = 0f
    private var terminalResult: GyroDriftCheckResult? = null

    val state: GyroDriftCheckResult
        get() = when (phase) {
            Phase.IDLE -> GyroDriftCheckResult.Idle
            Phase.RUNNING -> GyroDriftCheckResult.Running(lastElapsedNs, durationNs, lastSampleCount, lastMaxStickNorm)
            Phase.PASSED, Phase.FAILED -> terminalResult ?: GyroDriftCheckResult.Idle
        }

    val isRunning: Boolean
        get() = active

    fun start(config: MotionConfig, bias: GyroBias) {
        resetAccumulators()
        probeMapper.config = config.copy(gyroMode = GyroMode.ALWAYS)
        probeMapper.bias = bias
        probeMapper.recenter()
        active = true
        lastElapsedNs = 0L
        lastSampleCount = 0
        lastMaxStickNorm = 0f
        terminalResult = null
        phase = Phase.RUNNING
    }

    fun cancel() {
        active = false
        resetAccumulators()
        lastElapsedNs = 0L
        lastSampleCount = 0
        lastMaxStickNorm = 0f
        terminalResult = null
        phase = Phase.IDLE
    }

    fun onSample(
        rxRadPerSec: Float,
        ryRadPerSec: Float,
        rzRadPerSec: Float,
        timestampNs: Long,
        observedStickNorm: Float = -1f,
    ): Boolean {
        if (!active) return false
        if (!rxRadPerSec.isFinite() || !ryRadPerSec.isFinite() || !rzRadPerSec.isFinite()) {
            return finishFail(GyroDriftCheckResult.FailureReason.NON_FINITE_SAMPLE)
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
            return finishFail(GyroDriftCheckResult.FailureReason.MOVEMENT_DETECTED)
        }

        val stickNorm = if (observedStickNorm >= 0f && observedStickNorm.isFinite()) {
            observedStickNorm
        } else {
            probeMapper.onGyro(rxRadPerSec, ryRadPerSec, rzRadPerSec, timestampNs)
            hypot(probeMapper.rightX.toDouble(), probeMapper.rightY.toDouble()).toFloat() / MAX_AXIS_FLOAT
        }
        maxStickNorm = max(maxStickNorm, abs(stickNorm))
        sampleCount++

        if (elapsedNs >= durationNs) {
            if (sampleCount < minSamples) {
                return finishFail(GyroDriftCheckResult.FailureReason.INSUFFICIENT_SAMPLES)
            }
            val finalNorm = maxStickNorm
            val finalCount = sampleCount
            active = false
            resetAccumulators()
            lastElapsedNs = elapsedNs
            lastSampleCount = finalCount
            lastMaxStickNorm = finalNorm
            if (finalNorm <= epsilonNorm) {
                terminalResult = GyroDriftCheckResult.Passed(finalNorm, finalCount)
                phase = Phase.PASSED
            } else {
                terminalResult = GyroDriftCheckResult.Failed(
                    GyroDriftCheckResult.FailureReason.DRIFT_EXCEEDED,
                    finalNorm,
                    finalCount,
                )
                phase = Phase.FAILED
            }
            return true
        }

        lastElapsedNs = elapsedNs
        lastSampleCount = sampleCount
        lastMaxStickNorm = maxStickNorm
        return false
    }

    private fun finishFail(reason: GyroDriftCheckResult.FailureReason): Boolean {
        val finalNorm = maxStickNorm
        val finalCount = sampleCount
        active = false
        resetAccumulators()
        lastSampleCount = finalCount
        lastMaxStickNorm = finalNorm
        terminalResult = GyroDriftCheckResult.Failed(reason, finalNorm, finalCount)
        phase = Phase.FAILED
        return true
    }

    private fun resetAccumulators() {
        startNs = 0L
        hasStartNs = false
        sampleCount = 0
        maxStickNorm = 0f
        minX = Float.POSITIVE_INFINITY
        maxX = Float.NEGATIVE_INFINITY
        minY = Float.POSITIVE_INFINITY
        maxY = Float.NEGATIVE_INFINITY
        minZ = Float.POSITIVE_INFINITY
        maxZ = Float.NEGATIVE_INFINITY
        probeMapper.reset()
    }

    companion object {
        const val DEFAULT_DURATION_NS: Long = 60_000_000_000L
        const val DEFAULT_EPSILON_NORM: Float = 0.02f
        const val DEFAULT_MIN_SAMPLES: Int = 100
        const val DEFAULT_MAX_SPREAD_RAD_PER_SEC: Float = 0.06f
        private const val MAX_AXIS_FLOAT: Float = 32767f
    }
}
