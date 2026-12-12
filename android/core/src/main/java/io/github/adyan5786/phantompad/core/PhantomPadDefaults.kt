package io.github.adyan5786.phantompad.core

/**
 * Measured protocol and input defaults (P5.6 / P5.7 30+ min soak runs).
 */
object PhantomPadDefaults {
    const val SEND_CAP_HZ: Int = 125
    const val SEND_MIN_INTERVAL_MS: Long = 8L
    const val HEARTBEAT_HZ: Int = 30
    const val HEARTBEAT_INTERVAL_MS: Long = 33L

    const val ACK_TIMEOUT_MS: Long = 1_500L
    const val IDLE_TIMEOUT_MS: Long = 5L * 60_000L
    const val GIVE_UP_TIMEOUT_MS: Long = 20_000L
}
