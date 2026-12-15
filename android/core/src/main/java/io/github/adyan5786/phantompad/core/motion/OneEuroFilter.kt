package io.github.adyan5786.phantompad.core.motion

import kotlin.math.PI
import kotlin.math.abs

/**
 * Zero-allocation 1D 1-Euro low-pass filter for minimal-latency gyro smoothing.
 */
class OneEuroFilter {
    private var initialized = false
    private var lastTimestampNs = 0L
    private var value = 0f
    private var dx = 0f

    fun filter(x: Float, timestampNs: Long, params: OneEuroFilterParams): Float {
        if (!x.isFinite()) return value
        if (!initialized) {
            initialized = true
            lastTimestampNs = timestampNs
            value = x
            dx = 0f
            return value
        }
        val dtNs = timestampNs - lastTimestampNs
        if (dtNs <= 0L) return value
        val dt = dtNs * NS_TO_SEC
        lastTimestampNs = timestampNs
        if (dt > MAX_DT_SEC) {
            value = x
            dx = 0f
            return value
        }
        val rawDx = (x - value) / dt
        val dAlpha = alpha(dt, params.dCutoffHz)
        dx += dAlpha * (rawDx - dx)
        val fc = params.minCutoffHz + params.beta * abs(dx)
        val xAlpha = alpha(dt, fc)
        value += xAlpha * (x - value)
        return value
    }

    fun reset() {
        initialized = false
        lastTimestampNs = 0L
        value = 0f
        dx = 0f
    }

    private fun alpha(dt: Float, cutoffHz: Float): Float {
        val tau = 1f / (TWO_PI * cutoffHz)
        return dt / (dt + tau)
    }

    private companion object {
        const val NS_TO_SEC = 1e-9f
        const val MAX_DT_SEC = 0.25f
        const val TWO_PI = (2.0 * PI).toFloat()
    }
}
