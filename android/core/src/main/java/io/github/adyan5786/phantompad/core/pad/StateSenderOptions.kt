package io.github.adyan5786.phantompad.core.pad

import io.github.adyan5786.phantompad.core.PhantomPadDefaults

data class StateSenderOptions(
    val minIntervalMs: Long = PhantomPadDefaults.SEND_MIN_INTERVAL_MS,
    val heartbeatIntervalMs: Long = PhantomPadDefaults.HEARTBEAT_INTERVAL_MS,
) {
    init {
        require(minIntervalMs >= 0L) { "minIntervalMs cannot be negative: $minIntervalMs" }
        require(heartbeatIntervalMs > 0L) { "heartbeatIntervalMs must be positive: $heartbeatIntervalMs" }
    }
}
