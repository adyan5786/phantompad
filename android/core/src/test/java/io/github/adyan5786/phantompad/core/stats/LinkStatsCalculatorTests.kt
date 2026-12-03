package io.github.adyan5786.phantompad.core.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkStatsCalculatorTests {

    @Test
    fun rttSmootherInitializesOnFirstSampleAndAppliesEwma() {
        val rtt = RttSmoother(alpha = 0.125)
        assertFalse(rtt.hasSample)

        assertEquals(10.0, rtt.update(10.0), 1e-6)
        assertTrue(rtt.hasSample)
        assertEquals(10.0, rtt.latestMs, 1e-6)

        assertEquals(11.0, rtt.update(18.0), 1e-6)
        assertEquals(18.0, rtt.latestMs, 1e-6)

        assertEquals(11.0, rtt.update(-2.0), 1e-6)
        assertEquals(11.0, rtt.update(Double.NaN), 1e-6)

        rtt.reset()
        assertFalse(rtt.hasSample)
        assertEquals(0.0, rtt.smoothedMs, 1e-6)
    }

    @Test
    fun jitterCalculatorFollowsRfc3550Smoothing() {
        val jitter = JitterCalculator(gain = 1.0 / 16.0)
        assertFalse(jitter.hasSample)

        assertEquals(0.0, jitter.update(10.0), 1e-6)
        assertTrue(jitter.hasSample)
        assertEquals(1.0, jitter.update(26.0), 1e-6)
        assertEquals(0.9375, jitter.update(26.0), 1e-6)

        jitter.reset()
        assertFalse(jitter.hasSample)
        assertEquals(0.0, jitter.jitterMs, 1e-6)
    }

    @Test
    fun lossWindowEvictsOldEntriesAndResetsOnCounterRestart() {
        val loss = LossWindowCalculator(windowSize = 3)
        assertEquals(0.0, loss.lossPct, 1e-6)

        assertEquals(10.0, loss.updateCumulative(9L, 1L), 1e-6)
        assertEquals(5.0, loss.updateCumulative(19L, 1L), 1e-6)
        assertEquals(100.0 / 30.0, loss.updateCumulative(29L, 1L), 1e-6)

        // Evicts first entry (9, 1); remaining deltas total 30 received, 0 lost.
        assertEquals(0.0, loss.updateCumulative(39L, 1L), 1e-6)
        assertEquals(30L, loss.windowReceived)
        assertEquals(0L, loss.windowLost)

        // Session restart resets window.
        assertEquals(25.0, loss.updateCumulative(3L, 1L), 1e-6)
        assertEquals(3L, loss.windowReceived)
        assertEquals(1L, loss.windowLost)
    }

    @Test
    fun linkStatsCalculatorCombinesMetricsAndValidatesRttTimestamps() {
        assertEquals(-1L, LinkStatsCalculator.computeRttUs(1000L, 0L))
        assertEquals(-1L, LinkStatsCalculator.computeRttUs(1000L, 2000L))
        assertEquals(3500L, LinkStatsCalculator.computeRttUs(5500L, 2000L))

        val calc = LinkStatsCalculator(lossWindowSize = 10)
        val s1 = calc.recordAck(
            rttUs = 4000L,
            rxReceived = 10L,
            rxLost = 0L,
            rxOutOfOrder = 1L,
            hostLoadPct = 24,
            hostQueueDepth = 2,
            ackCounter = 100L,
        )
        assertEquals(4.0, s1.latestRttMs, 1e-6)
        assertEquals(4.0, s1.smoothedRttMs, 1e-6)
        assertEquals(0.0, s1.jitterMs, 1e-6)
        assertEquals(0.0, s1.lossPct, 1e-6)
        assertEquals(24, s1.hostLoadPct)
        assertEquals(1L, s1.sampleCount)

        val s2 = calc.recordAck(
            rttUs = -1L,
            rxReceived = 19L,
            rxLost = 1L,
            rxOutOfOrder = 1L,
            hostLoadPct = 30,
            hostQueueDepth = 0,
            ackCounter = 110L,
        )
        assertEquals(4.0, s2.smoothedRttMs, 1e-6)
        assertEquals(5.0, s2.lossPct, 1e-6)
        assertEquals(30, s2.hostLoadPct)
        assertEquals(2L, s2.sampleCount)
    }
}
