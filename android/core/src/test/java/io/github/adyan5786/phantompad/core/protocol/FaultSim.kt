package io.github.adyan5786.phantompad.core.protocol

data class FaultSimOptions(
    val seed: Int = 1,
    val lossRate: Double = 0.0,
    val duplicateRate: Double = 0.0,
    val reorderRate: Double = 0.0,
    val baseDelayMs: Int = 0,
    val jitterMs: Int = 0,
    val reorderMaxDelayMs: Int = 40,
    val duplicateMaxDelayMs: Int = 15,
) {
    init {
        validateRate(lossRate, "lossRate")
        validateRate(duplicateRate, "duplicateRate")
        validateRate(reorderRate, "reorderRate")
        require(baseDelayMs >= 0) { "baseDelayMs cannot be negative: $baseDelayMs" }
        require(jitterMs >= 0) { "jitterMs cannot be negative: $jitterMs" }
        require(reorderMaxDelayMs >= 0) { "reorderMaxDelayMs cannot be negative: $reorderMaxDelayMs" }
        require(duplicateMaxDelayMs >= 0) { "duplicateMaxDelayMs cannot be negative: $duplicateMaxDelayMs" }
    }

    private companion object {
        fun validateRate(rate: Double, name: String) {
            require(!rate.isNaN() && rate in 0.0..1.0) { "$name must be within [0, 1]: $rate" }
        }
    }
}

data class ScheduledPacket<T>(
    val deliveryTimeMs: Int,
    val sendIndex: Int,
    val isDuplicate: Boolean,
    val payload: T,
)

class FaultSim(private val options: FaultSimOptions = FaultSimOptions()) {
    private var rngState: ULong = options.seed.toUInt().toULong() + 0x9E3779B97F4A7C15uL

    fun <T> simulate(packets: List<Pair<Int, T>>): List<ScheduledPacket<T>> {
        val delivered = ArrayList<ScheduledPacket<T>>(packets.size)
        for (i in packets.indices) {
            val (sendTimeMs, payload) = packets[i]
            simulateOne(sendTimeMs, i, payload, delivered)
        }
        delivered.sortWith { a, b ->
            val timeCmp = a.deliveryTimeMs.compareTo(b.deliveryTimeMs)
            if (timeCmp != 0) return@sortWith timeCmp
            val idxCmp = a.sendIndex.compareTo(b.sendIndex)
            if (idxCmp != 0) idxCmp else a.isDuplicate.compareTo(b.isDuplicate)
        }
        return delivered
    }

    fun <T> simulateOne(
        sendTimeMs: Int,
        sendIndex: Int,
        payload: T,
        out: MutableList<ScheduledPacket<T>>,
    ) {
        val lossDraw = nextUnitDouble()
        val jitterDraw = nextInt(options.jitterMs + 1)
        val reorderDraw = nextUnitDouble()
        val reorderDelay = if (options.reorderMaxDelayMs > 0) nextInt(1, options.reorderMaxDelayMs + 1) else 0
        val dupDraw = nextUnitDouble()
        val dupDelay = nextInt(options.duplicateMaxDelayMs + 1)

        if (lossDraw < options.lossRate) return

        var deliveryMs = sendTimeMs + options.baseDelayMs + jitterDraw
        if (reorderDraw < options.reorderRate) {
            deliveryMs += reorderDelay
        }

        out.add(ScheduledPacket(deliveryMs, sendIndex, false, payload))
        if (dupDraw < options.duplicateRate) {
            out.add(ScheduledPacket(deliveryMs + dupDelay, sendIndex, true, payload))
        }
    }

    private fun nextUInt64(): ULong {
        rngState += 0x9E3779B97F4A7C15uL
        var z = rngState
        z = (z xor (z shr 30)) * 0xBF58476D1CE4E5B9uL
        z = (z xor (z shr 27)) * 0x94D049BB133111EBuL
        return z xor (z shr 31)
    }

    private fun nextUnitDouble(): Double =
        (nextUInt64() shr 11).toDouble() * (1.0 / (1uL shl 53).toDouble())

    private fun nextInt(maxExclusive: Int): Int =
        if (maxExclusive <= 1) 0 else (nextUInt64() % maxExclusive.toUInt()).toInt()

    private fun nextInt(minInclusive: Int, maxExclusive: Int): Int =
        if (maxExclusive <= minInclusive) minInclusive else minInclusive + nextInt(maxExclusive - minInclusive)
}
