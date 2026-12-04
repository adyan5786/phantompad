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
        )

        val row = PhoneStatsCsvFormatter.formatRow(sample)
        assertEquals("2026-12-04T04:00:01.000Z,4.50,9.25,12.10,1.23,0.50,125", row)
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
        )

        val row = PhoneStatsCsvFormatter.formatRow(sample)
        assertEquals("2026-12-04T04:00:01.000Z,,,,,0.00,0", row)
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
            assertTrue(lines[1].endsWith(",125"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
