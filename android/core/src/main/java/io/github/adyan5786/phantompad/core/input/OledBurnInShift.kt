package io.github.adyan5786.phantompad.core.input

import io.github.adyan5786.phantompad.core.time.IClock

/**
 * Pure, zero-allocation OLED burn-in pixel-shift helper.
 *
 * Cycles deterministically through an 8-point perimeter pattern within [-2, +2] units,
 * advancing one step every [STEP_INTERVAL_MS] (60,000 ms).
 */
object OledBurnInShift {
    const val STEP_INTERVAL_MS: Long = 60_000L
    const val STEP_COUNT: Int = 8
    const val MAX_OFFSET_UNITS: Int = 2

    private val OFFSETS_X: IntArray = intArrayOf(0, 1, 2, 1, 0, -1, -2, -1)
    private val OFFSETS_Y: IntArray = intArrayOf(-2, -1, 0, 1, 2, 1, 0, -1)

    fun stepIndex(elapsedMs: Long): Int {
        if (elapsedMs <= 0L) return 0
        return ((elapsedMs / STEP_INTERVAL_MS) % STEP_COUNT).toInt()
    }

    fun offsetX(elapsedMs: Long): Int = OFFSETS_X[stepIndex(elapsedMs)]

    fun offsetY(elapsedMs: Long): Int = OFFSETS_Y[stepIndex(elapsedMs)]

    fun offsetX(clock: IClock, startNs: Long): Int =
        offsetX((clock.nowNs() - startNs) / 1_000_000L)

    fun offsetY(clock: IClock, startNs: Long): Int =
        offsetY((clock.nowNs() - startNs) / 1_000_000L)
}
