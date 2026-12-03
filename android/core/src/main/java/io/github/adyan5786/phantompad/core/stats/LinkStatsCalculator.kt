package io.github.adyan5786.phantompad.core.stats

import kotlin.math.abs
import kotlin.math.roundToLong

data class LinkStatsSnapshot(
    val latestRttMs: Double,
    val smoothedRttMs: Double,
    val jitterMs: Double,
    val lossPct: Double,
    val windowReceived: Long,
    val windowLost: Long,
    val rxOutOfOrder: Long,
    val hostLoadPct: Int,
    val hostQueueDepth: Int,
    val ackCounter: Long,
    val sampleCount: Long,
) {
    companion object {
        val EMPTY = LinkStatsSnapshot(
            latestRttMs = 0.0,
            smoothedRttMs = 0.0,
            jitterMs = 0.0,
            lossPct = 0.0,
            windowReceived = 0L,
            windowLost = 0L,
            rxOutOfOrder = 0L,
            hostLoadPct = UNKNOWN_HOST_LOAD,
            hostQueueDepth = 0,
            ackCounter = 0L,
            sampleCount = 0L,
        )
    }
}

const val UNKNOWN_HOST_LOAD = 255

class RttSmoother(private val alpha: Double = 0.125) {
    init {
        require(!alpha.isNaN() && alpha > 0.0 && alpha <= 1.0) { "alpha must be in (0, 1]" }
    }

    var hasSample: Boolean = false
        private set
    var latestMs: Double = 0.0
        private set
    var smoothedMs: Double = 0.0
        private set

    fun update(sampleMs: Double): Double {
        if (sampleMs.isNaN() || sampleMs.isInfinite() || sampleMs < 0.0) {
            return smoothedMs
        }
        latestMs = sampleMs
        if (!hasSample) {
            smoothedMs = sampleMs
            hasSample = true
        } else {
            smoothedMs += (sampleMs - smoothedMs) * alpha
        }
        return smoothedMs
    }

    fun reset() {
        hasSample = false
        latestMs = 0.0
        smoothedMs = 0.0
    }
}

class JitterCalculator(private val gain: Double = 1.0 / 16.0) {
    init {
        require(!gain.isNaN() && gain > 0.0 && gain <= 1.0) { "gain must be in (0, 1]" }
    }

    var hasSample: Boolean = false
        private set
    private var prevSampleMs: Double = 0.0
    var jitterMs: Double = 0.0
        private set

    fun update(sampleMs: Double): Double {
        if (sampleMs.isNaN() || sampleMs.isInfinite() || sampleMs < 0.0) {
            return jitterMs
        }
        if (!hasSample) {
            prevSampleMs = sampleMs
            jitterMs = 0.0
            hasSample = true
        } else {
            val diff = abs(sampleMs - prevSampleMs)
            jitterMs += (diff - jitterMs) * gain
            prevSampleMs = sampleMs
        }
        return jitterMs
    }

    fun reset() {
        hasSample = false
        prevSampleMs = 0.0
        jitterMs = 0.0
    }
}

class LossWindowCalculator(windowSize: Int = 100) {
    init {
        require(windowSize > 0) { "windowSize must be positive" }
    }

    private val receivedRing = LongArray(windowSize)
    private val lostRing = LongArray(windowSize)
    private var head: Int = 0
    private var count: Int = 0
    private var hasBaseline: Boolean = false
    private var lastCumulativeReceived: Long = 0L
    private var lastCumulativeLost: Long = 0L

    var windowReceived: Long = 0L
        private set
    var windowLost: Long = 0L
        private set

    val windowSize: Int get() = receivedRing.size

    val lossPct: Double
        get() {
            val total = windowReceived + windowLost
            if (total <= 0L) return 0.0
            return ((windowLost * 100.0) / total).coerceIn(0.0, 100.0)
        }

    fun updateCumulative(cumulativeReceived: Long, cumulativeLost: Long): Double {
        val rx = cumulativeReceived.coerceAtLeast(0L)
        val lost = cumulativeLost.coerceAtLeast(0L)
        if (hasBaseline && (rx < lastCumulativeReceived || lost < lastCumulativeLost)) {
            reset()
        }
        val deltaRx = if (hasBaseline) rx - lastCumulativeReceived else rx
        val deltaLost = if (hasBaseline) lost - lastCumulativeLost else lost
        hasBaseline = true
        lastCumulativeReceived = rx
        lastCumulativeLost = lost
        return updateDelta(deltaRx, deltaLost)
    }

    fun updateDelta(deltaReceived: Long, deltaLost: Long): Double {
        val drx = deltaReceived.coerceAtLeast(0L)
        val dlost = deltaLost.coerceAtLeast(0L)
        if (drx == 0L && dlost == 0L) return lossPct

        if (count == receivedRing.size) {
            windowReceived -= receivedRing[head]
            windowLost -= lostRing[head]
        } else {
            count++
        }

        receivedRing[head] = drx
        lostRing[head] = dlost
        windowReceived += drx
        windowLost += dlost

        head++
        if (head == receivedRing.size) head = 0
        return lossPct
    }

    fun reset() {
        receivedRing.fill(0L)
        lostRing.fill(0L)
        head = 0
        count = 0
        windowReceived = 0L
        windowLost = 0L
        hasBaseline = false
        lastCumulativeReceived = 0L
        lastCumulativeLost = 0L
    }
}

class LinkStatsCalculator(
    lossWindowSize: Int = 100,
    rttAlpha: Double = 0.125,
    jitterGain: Double = 1.0 / 16.0,
) {
    private val rtt = RttSmoother(rttAlpha)
    private val jitter = JitterCalculator(jitterGain)
    private val loss = LossWindowCalculator(lossWindowSize)

    private var rxOutOfOrder: Long = 0L
    private var hostLoadPct: Int = UNKNOWN_HOST_LOAD
    private var hostQueueDepth: Int = 0
    private var ackCounter: Long = 0L
    private var sampleCount: Long = 0L

    fun recordAck(
        rttUs: Long,
        rxReceived: Long,
        rxLost: Long,
        rxOutOfOrder: Long,
        hostLoadPct: Int,
        hostQueueDepth: Int,
        ackCounter: Long,
    ): LinkStatsSnapshot {
        if (rttUs >= 0L) {
            val rttMs = rttUs / 1000.0
            rtt.update(rttMs)
            jitter.update(rttMs)
        }
        loss.updateCumulative(rxReceived, rxLost)
        this.rxOutOfOrder = rxOutOfOrder
        this.hostLoadPct = hostLoadPct
        this.hostQueueDepth = hostQueueDepth
        this.ackCounter = ackCounter
        sampleCount++
        return snapshot()
    }

    fun snapshot(): LinkStatsSnapshot = LinkStatsSnapshot(
        latestRttMs = rtt.latestMs,
        smoothedRttMs = rtt.smoothedMs,
        jitterMs = jitter.jitterMs,
        lossPct = loss.lossPct,
        windowReceived = loss.windowReceived,
        windowLost = loss.windowLost,
        rxOutOfOrder = rxOutOfOrder,
        hostLoadPct = hostLoadPct,
        hostQueueDepth = hostQueueDepth,
        ackCounter = ackCounter,
        sampleCount = sampleCount,
    )

    fun reset() {
        rtt.reset()
        jitter.reset()
        loss.reset()
        rxOutOfOrder = 0L
        hostLoadPct = UNKNOWN_HOST_LOAD
        hostQueueDepth = 0
        ackCounter = 0L
        sampleCount = 0L
    }

    companion object {
        fun computeRttUs(nowUs: Long, echoedPhoneTimestampUs: Long): Long {
            if (echoedPhoneTimestampUs <= 0L || nowUs < echoedPhoneTimestampUs) return -1L
            return nowUs - echoedPhoneTimestampUs
        }

        fun formatTenthsMs(valueMs: Double): String {
            val tenths = (valueMs * 10.0).roundToLong().coerceAtLeast(0L)
            return "${tenths / 10}.${tenths % 10}"
        }
    }
}
