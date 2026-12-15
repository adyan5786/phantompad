package io.github.adyan5786.phantompad.core.pad

import io.github.adyan5786.phantompad.core.protocol.RumblePayload
import io.github.adyan5786.phantompad.core.session.PhoneSessionState
import io.github.adyan5786.phantompad.core.time.IClock
import io.github.adyan5786.phantompad.core.time.ScheduledTask
import java.io.Closeable
import kotlin.math.roundToInt

interface RumbleSink {
    fun vibrate(amplitude: Int, durationMs: Int)
    fun cancel()
}

object RumbleMapper {
    const val MAX_RUMBLE_DURATION_MS = 500
    const val PRESS_HAPTIC_DURATION_MS = 12
    private const val MAX_U16 = 65535.0

    fun motorToAmplitude(leftMotor: Int, rightMotor: Int): Int {
        val left = leftMotor.coerceIn(0, 65535)
        val right = rightMotor.coerceIn(0, 65535)
        if (left == 0 && right == 0) return 0
        val weighted = (0.7 * left + 0.3 * right) / MAX_U16
        return (weighted * 255.0).roundToInt().coerceIn(1, 255)
    }

    fun scaleAmplitude(amplitude: Int, strengthPct: Int): Int {
        val amp = amplitude.coerceIn(0, 255)
        if (amp == 0 || strengthPct <= 0) return 0
        val pct = strengthPct.coerceIn(1, 100)
        if (pct == 100) return amp
        return ((amp * pct + 50) / 100).coerceIn(1, 255)
    }

    fun clampDurationMs(durationMs: Int): Int = durationMs.coerceIn(0, MAX_RUMBLE_DURATION_MS)

    fun pressStrengthToAmplitude(strengthPct: Int): Int {
        if (strengthPct <= 0) return 0
        val clamped = strengthPct.coerceIn(1, 100)
        return ((clamped * 255 + 50) / 100).coerceIn(1, 255)
    }
}

/**
 * Translates incoming [RumblePayload] frames to [RumbleSink] calls and guarantees
 * motor cancellation on zero frames, duration expiry, session end, suspend, or link loss.
 */
class RumbleController(
    private val clock: IClock,
    private val sink: RumbleSink,
    private val strengthPctProvider: () -> Int = { 100 },
) : Closeable {

    private var expiryTask: ScheduledTask? = null
    private var isVibrating = false
    private var closed = false

    val isActive: Boolean get() = isVibrating

    fun onRumble(payload: RumblePayload) {
        if (closed) return
        val rawAmplitude = RumbleMapper.motorToAmplitude(payload.leftMotor, payload.rightMotor)
        val amplitude = RumbleMapper.scaleAmplitude(rawAmplitude, strengthPctProvider())
        val durationMs = RumbleMapper.clampDurationMs(payload.durationMs)
        if (amplitude <= 0 || durationMs <= 0) {
            stop()
            return
        }
        expiryTask?.cancel()
        isVibrating = true
        sink.vibrate(amplitude, durationMs)
        expiryTask = clock.schedule(durationMs.toLong() * MS_TO_NS) {
            expiryTask = null
            if (isVibrating) {
                isVibrating = false
                sink.cancel()
            }
        }
    }

    fun onSessionStateChanged(state: PhoneSessionState) {
        if (state != PhoneSessionState.Active && state != PhoneSessionState.Weak) {
            stop()
        }
    }

    fun stop() {
        expiryTask?.cancel()
        expiryTask = null
        if (isVibrating) {
            isVibrating = false
            sink.cancel()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        stop()
    }

    private companion object {
        const val MS_TO_NS = 1_000_000L
    }
}
