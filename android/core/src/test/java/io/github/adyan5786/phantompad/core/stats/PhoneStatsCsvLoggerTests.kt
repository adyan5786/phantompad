package io.github.adyan5786.phantompad.core.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PhoneStatsCsvLoggerTests {
    @Test
    fun formatRow_formatsUtcAndMetrics() {
        val sample = PhoneStatsSample(
            timestampUtcMs = 1796356801000L, // 2026-12-04T04:00:01.000Z
            rttP50Ms = 4.5,
            rttP95Ms = 9.25,
            rttP99Ms = 12.1,
            jitterMs = 1.23,
            lossPct = 0.5,
            framesPerS = 125L,
            acksReceived = 20L,
            sendGapMaxMs = 16.25,
            ackGapMaxMs = 52.5,
            trafficClass = 184,
        )

        val row = PhoneStatsCsvFormatter.formatRow(sample)
        assertEquals("2026-12-04T04:00:01.000Z,4.50,9.25,12.10,1.23,0.50,125,20,16.25,52.50,184", row)
    }

    @Test
    fun formatRow_writesEmptyCellsWhenRttAndJitterAreNaN() {
        val sample = PhoneStatsSample(
            timestampUtcMs = 1796356801000L,
            rttP50Ms = Double.NaN,
            rttP95Ms = Double.NaN,
            rttP99Ms = Double.NaN,
            jitterMs = Double.NaN,
            lossPct = 0.0,
            framesPerS = 0L,
            acksReceived = 0L,
            sendGapMaxMs = 8.0,
            ackGapMaxMs = 0.0,
        )

        val row = PhoneStatsCsvFormatter.formatRow(sample)
        assertEquals("2026-12-04T04:00:01.000Z,,,,,0.00,0,0,8.00,0.00,0", row)
    }

    @Test
    fun intervalGapTracker_tracksCountMaxGapAndResetsEachInterval() {
        val tracker = IntervalGapTracker()
        tracker.record(10_000_000L) // 10 ms
        tracker.record(18_000_000L) // +8 ms
        tracker.record(43_000_000L) // +25 ms
        tracker.record(51_000_000L) // +8 ms

        assertEquals(4L, tracker.takeCountAndReset())
        assertEquals(25.0, tracker.takeMaxGapMsAndReset(), 0.001)
        assertEquals(0L, tracker.takeCountAndReset())
        assertEquals(0.0, tracker.takeMaxGapMsAndReset(), 0.001)

        // First event of next interval continues gap from previous interval's last event.
        tracker.record(61_000_000L) // +10 ms
        assertEquals(1L, tracker.takeCountAndReset())
        assertEquals(10.0, tracker.takeMaxGapMsAndReset(), 0.001)

        tracker.reset()
        tracker.record(200_000_000L)
        assertEquals(1L, tracker.takeCountAndReset())
        assertEquals(0.0, tracker.takeMaxGapMsAndReset(), 0.001)
    }

    @Test
    fun percentile_computesExpectedValues() {
        val sorted = doubleArrayOf(2.0, 4.0, 6.0, 8.0, 10.0)
        assertEquals(6.0, PhoneStatsCsvFormatter.percentile(sorted, 5, 50.0), 0.001)
        assertEquals(9.6, PhoneStatsCsvFormatter.percentile(sorted, 5, 95.0), 0.001)
        assertEquals(0.0, PhoneStatsCsvFormatter.percentile(sorted, 0, 50.0), 0.001)
    }

    @Test
    fun append_rollsOverAndKeepsMax7Files() {
        val dir = Files.createTempDirectory("phantompad-phone-stats-").toFile()
        try {
            val logger = PhoneStatsCsvLogger(dir, maxFiles = 7)
            val baseMs = 1796356800000L // 2026-12-04T04:00:00.000Z
            val dayMs = 86_400_000L

            for (day in 0 until 9) {
                logger.append(
                    PhoneStatsSample(
                        timestampUtcMs = baseMs + day * dayMs,
                        rttP50Ms = 5.0,
                        rttP95Ms = 8.0,
                        rttP99Ms = 10.0,
                        jitterMs = 0.5,
                        lossPct = 0.0,
                        framesPerS = 125L,
                        acksReceived = 20L,
                        sendGapMaxMs = 8.5,
                        ackGapMaxMs = 50.0,
                    )
                )
            }

            val files = dir.listFiles { _, name ->
                name.startsWith("stats-phone-") && name.endsWith(".csv")
            }!!.sortedBy { it.name }

            assertEquals(7, files.size)
            assertEquals("stats-phone-20261206.csv", files.first().name)
            assertEquals("stats-phone-20261212.csv", files.last().name)
            val lines = files.last().readLines()
            assertEquals(2, lines.size)
            assertEquals(PhoneStatsCsvFormatter.HEADER, lines[0])
            assertTrue(lines[1].endsWith(",125,20,8.50,50.00,0"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
