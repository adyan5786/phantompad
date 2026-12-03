using System.Globalization;

namespace StatsSummary;

public sealed record MinuteSummary(
    string MinuteUtc,
    int SampleCount,
    double P50RttMs,
    double P95RttMs,
    double P99RttMs,
    double LossPct,
    double LongestGapMs,
    long WatchdogEvents);

public sealed record OverallSummary(
    int SampleCount,
    double P50RttMs,
    double P95RttMs,
    double P99RttMs,
    double LossPct,
    double LongestGapMs,
    long WatchdogEvents,
    IReadOnlyList<MinuteSummary> PerMinute);

public static class StatsAnalyzer
{
    public const double DefaultWatchdogGapThresholdMs = 250.0;

    public static OverallSummary AnalyzeCsv(
        string csvContent,
        double watchdogGapThresholdMs = DefaultWatchdogGapThresholdMs)
    {
        using var reader = new StringReader(csvContent);
        string? headerLine = reader.ReadLine();
        if (string.IsNullOrWhiteSpace(headerLine))
            return EmptySummary();

        var columns = ParseHeader(headerLine);
        var rows = new List<ParsedRow>();

        string? line;
        while ((line = reader.ReadLine()) is not null)
        {
            if (string.IsNullOrWhiteSpace(line))
                continue;

            if (TryParseRow(line, columns, watchdogGapThresholdMs, out var row))
                rows.Add(row);
        }

        if (rows.Count == 0)
            return EmptySummary();

        var perMinute = rows
            .GroupBy(static r => r.MinuteUtc, StringComparer.Ordinal)
            .OrderBy(static g => g.Key, StringComparer.Ordinal)
            .Select(g => SummarizeGroup(g.Key, g.ToList()))
            .ToList();

        var overall = SummarizeGroup("OVERALL", rows);
        return new OverallSummary(
            overall.SampleCount,
            overall.P50RttMs,
            overall.P95RttMs,
            overall.P99RttMs,
            overall.LossPct,
            overall.LongestGapMs,
            overall.WatchdogEvents,
            perMinute);
    }

    private static OverallSummary EmptySummary() =>
        new(0, 0, 0, 0, 0, 0, 0, Array.Empty<MinuteSummary>());

    private static Dictionary<string, int> ParseHeader(string headerLine)
    {
        var map = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        string[] parts = headerLine.Split(',');
        for (int i = 0; i < parts.Length; i++)
            map[parts[i].Trim()] = i;
        return map;
    }

    private static bool TryParseRow(
        string line,
        Dictionary<string, int> columns,
        double watchdogGapThresholdMs,
        out ParsedRow row)
    {
        string[] parts = line.Split(',');
        if (!TryGetString(parts, columns, "timestamp_utc", out string tsRaw) ||
            !DateTimeOffset.TryParse(tsRaw, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var ts))
        {
            row = default;
            return false;
        }

        string minuteUtc = ts.UtcDateTime.ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture);
        double rttMs = TryGetDouble(parts, columns, "rtt_ms", out double rtt) ? rtt : 0.0;
        double gapMs = TryGetDouble(parts, columns, "longest_gap_ms", out double gap) ? gap : 0.0;
        double lossPct = TryGetDouble(parts, columns, "loss_pct", out double loss) ? loss : 0.0;

        long watchdog = TryGetLong(parts, columns, "watchdog_events", out long wd)
            ? wd
            : (gapMs >= watchdogGapThresholdMs ? 1L : 0L);

        row = new ParsedRow(minuteUtc, rttMs, lossPct, gapMs, watchdog);
        return true;
    }

    private static MinuteSummary SummarizeGroup(string minuteUtc, List<ParsedRow> rows)
    {
        var rtts = new double[rows.Count];
        double lossSum = 0;
        double maxGap = 0;
        long watchdogSum = 0;

        for (int i = 0; i < rows.Count; i++)
        {
            rtts[i] = rows[i].RttMs;
            lossSum += rows[i].LossPct;
            if (rows[i].LongestGapMs > maxGap)
                maxGap = rows[i].LongestGapMs;
            watchdogSum += rows[i].WatchdogEvents;
        }

        Array.Sort(rtts);
        return new MinuteSummary(
            minuteUtc,
            rows.Count,
            Percentile(rtts, 0.50),
            Percentile(rtts, 0.95),
            Percentile(rtts, 0.99),
            lossSum / rows.Count,
            maxGap,
            watchdogSum);
    }

    public static double Percentile(double[] sortedValues, double p)
    {
        if (sortedValues.Length == 0)
            return 0.0;
        if (sortedValues.Length == 1)
            return sortedValues[0];

        double index = p * (sortedValues.Length - 1);
        int lo = (int)Math.Floor(index);
        int hi = (int)Math.Ceiling(index);
        if (lo == hi)
            return sortedValues[lo];

        double frac = index - lo;
        return sortedValues[lo] + frac * (sortedValues[hi] - sortedValues[lo]);
    }

    private static bool TryGetString(string[] parts, Dictionary<string, int> columns, string name, out string value)
    {
        if (columns.TryGetValue(name, out int idx) && idx >= 0 && idx < parts.Length)
        {
            value = parts[idx].Trim();
            return value.Length > 0;
        }
        value = string.Empty;
        return false;
    }

    private static bool TryGetDouble(string[] parts, Dictionary<string, int> columns, string name, out double value)
    {
        if (TryGetString(parts, columns, name, out string raw) &&
            double.TryParse(raw, NumberStyles.Float, CultureInfo.InvariantCulture, out value))
        {
            return true;
        }
        value = 0.0;
        return false;
    }

    private static bool TryGetLong(string[] parts, Dictionary<string, int> columns, string name, out long value)
    {
        if (TryGetString(parts, columns, name, out string raw) &&
            long.TryParse(raw, NumberStyles.Integer, CultureInfo.InvariantCulture, out value))
        {
            return true;
        }
        value = 0;
        return false;
    }

    private readonly record struct ParsedRow(
        string MinuteUtc,
        double RttMs,
        double LossPct,
        double LongestGapMs,
        long WatchdogEvents);
}
