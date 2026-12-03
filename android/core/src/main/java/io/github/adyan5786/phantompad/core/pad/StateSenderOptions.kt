package io.github.adyan5786.phantompad.core.pad

data class StateSenderOptions(
    val minIntervalMs: Long = 8L,
    val heartbeatIntervalMs: Long = 33L,
) {
    init {
        require(minIntervalMs >= 0L) { "minIntervalMs cannot be negative: $minIntervalMs" }
        require(heartbeatIntervalMs > 0L) { "heartbeatIntervalMs must be positive: $heartbeatIntervalMs" }
    }
}
