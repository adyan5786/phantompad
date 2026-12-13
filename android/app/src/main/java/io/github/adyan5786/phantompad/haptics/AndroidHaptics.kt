package io.github.adyan5786.phantompad.haptics

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import io.github.adyan5786.phantompad.core.pad.RumbleMapper
import io.github.adyan5786.phantompad.core.pad.RumbleSink

class AndroidHaptics(context: Context) : RumbleSink {

    private val vibrator: Vibrator? = context
        .getSystemService(VibratorManager::class.java)
        ?.defaultVibrator
        ?.takeIf { it.hasVibrator() }

    private val hasAmplitudeControl: Boolean = vibrator?.hasAmplitudeControl() == true

    override fun vibrate(amplitude: Int, durationMs: Int) {
        val vib = vibrator ?: return
        if (amplitude <= 0 || durationMs <= 0) {
            vib.cancel()
            return
        }
        val amp = if (hasAmplitudeControl) amplitude.coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
        vib.vibrate(VibrationEffect.createOneShot(durationMs.toLong(), amp))
    }

    override fun cancel() {
        vibrator?.cancel()
    }

    fun triggerPress(strengthPct: Int) {
        val amp = RumbleMapper.pressStrengthToAmplitude(strengthPct)
        if (amp <= 0) return
        vibrate(amp, RumbleMapper.PRESS_HAPTIC_DURATION_MS)
    }
}
