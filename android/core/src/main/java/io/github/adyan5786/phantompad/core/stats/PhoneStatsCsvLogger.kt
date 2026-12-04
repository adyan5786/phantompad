package io.github.adyan5786.phantompad.core.stats

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class PhoneStatsSample(
    val timestampUtcMs: Long,
    val rttP50Ms: Double,
    val rttP95Ms: Double,
    val rttP99Ms: Double,
    val jitterMs: Double,
    val lossPct: Double,
    val framesPerS: Long,
)

object PhoneStatsCsvFormatter {
    const val HEADER = "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s"

    fun formatRow(sample: PhoneStatsSample): String {
        val ts = formatUtcIso(sample.timestampUtcMs)
        val p50 = if (sample.rttP50Ms.isNaN()) "" else String.format(Locale.US, "%.2f", sample.rttP50Ms)
        val p95 = if (sample.rttP95Ms.isNaN()) "" else String.format(Locale.US, "%.2f", sample.rttP95Ms)
        val p99 = if (sample.rttP99Ms.isNaN()) "" else String.format(Locale.US, "%.2f", sample.rttP99Ms)
        val jit = if (sample.jitterMs.isNaN()) "" else String.format(Locale.US, "%.2f", sample.jitterMs)
        return String.format(
            Locale.US,
            "%s,%s,%s,%s,%s,%.2f,%d",
            ts,
            p50,
            p95,
            p99,
            jit,
            sample.lossPct,
            sample.framesPerS,
        )
    }

    fun formatUtcIso(timestampUtcMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(timestampUtcMs))
    }

    fun formatUtcDate(timestampUtcMs: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(timestampUtcMs))
    }

    fun percentile(sortedAsc: DoubleArray, count: Int, p: Double): Double {
        if (count <= 0) return 0.0
        if (count == 1) return sortedAsc[0]
        val rank = (p / 100.0) * (count - 1)
        val lo = rank.toInt()
        val hi = (lo + 1).coerceAtMost(count - 1)
        val frac = rank - lo
        return sortedAsc[lo] + (sortedAsc[hi] - sortedAsc[lo]) * frac
    }
}

class PhoneStatsCsvLogger(
    private val directory: File,
    private val maxFiles: Int = 7,
) {
    init {
        require(maxFiles > 0) { "maxFiles must be positive" }
    }

    private var currentDate: String? = null

    fun append(sample: PhoneStatsSample) {
        if (!directory.exists()) {
            directory.mkdirs()
        }
        val dateStr = PhoneStatsCsvFormatter.formatUtcDate(sample.timestampUtcMs)
        val file = File(directory, "stats-phone-$dateStr.csv")
        val needsHeader = !file.exists() || file.length() == 0L
        file.appendText(
            buildString {
                if (needsHeader) {
                    append(PhoneStatsCsvFormatter.HEADER)
                    append('\n')
                }
                append(PhoneStatsCsvFormatter.formatRow(sample))
                append('\n')
            }
        )
        if (currentDate != dateStr) {
            currentDate = dateStr
            pruneOldFiles()
        }
    }

    private fun pruneOldFiles() {
        val files = directory.listFiles { _, name ->
            name.startsWith("stats-phone-") && name.endsWith(".csv")
        } ?: return
        if (files.size <= maxFiles) return
        files.sortBy { it.name }
        val toDelete = files.size - maxFiles
        for (i in 0 until toDelete) {
            files[i].delete()
        }
    }
}
