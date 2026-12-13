using System.Globalization;

namespace StatsSummary;

public sealed record MinuteSummary(
    string MinuteUtc,
    int SampleCount,
    int RttSampleCount,
    double P50RttMs,
    double P95RttMs,
    double P99RttMs,
    double LossPct,
    double LongestGapMs,
    long WatchdogEvents,
    double MedianFramesPerSec = 0.0);

public sealed record OverallSummary(
    int SampleCount,
    int RttSampleCount,
    double P50RttMs,
    double P95RttMs,
    double P99RttMs,
    double LossPct,
    double LongestGapMs,
    long WatchdogEvents,
    IReadOnlyList<MinuteSummary> PerMinute,
    bool IsPhoneCsv = false,
    int NoAckSeconds = 0,
    int LongestNoAckRunSeconds = 0,
    double P99LongestGapMs = 0.0,
    double P99SendGapMaxMs = 0.0,
    double P99AckGapMaxMs = 0.0,
    double P99AckSendGapMaxMs = 0.0,
    int SecondsAbove40Fps = 0,
    double MedianFramesPerSec = 0.0,
    double? FirstHostLoadPct = null,
    double? MedianHostLoadPct = null,
    double? MaxHostLoadPct = null,
    IReadOnlyList<int>? TrafficClasses = null);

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
        bool isPhoneCsv = columns.ContainsKey("rtt_p50_ms") && !columns.ContainsKey("rtt_ms");
        var rows = new List<ParsedRow>();

        string? line;
        while ((line = reader.ReadLine()) is not null)
        {
            if (string.IsNullOrWhiteSpace(line))
                continue;

            if (TryParseRow(line, columns, watchdogGapThresholdMs, isPhoneCsv, out var row))
                rows.Add(row);
        }

        if (rows.Count == 0)
            return EmptySummary(isPhoneCsv);

        if (!isPhoneCsv)
        {
            int firstActive = rows.FindIndex(static r => r.FramesPerSec > 0.0);
            if (firstActive < 0)
                return EmptySummary(isPhoneCsv);
            int lastActive = rows.FindLastIndex(static r => r.FramesPerSec > 0.0);
            if (firstActive > 0 || lastActive < rows.Count - 1)
                rows = rows.GetRange(firstActive, lastActive - firstActive + 1);
        }

        var perMinute = rows
            .GroupBy(static r => r.MinuteUtc, StringComparer.Ordinal)
            .OrderBy(static g => g.Key, StringComparer.Ordinal)
            .Select(g => SummarizeGroup(g.Key, g.ToList(), isPhoneCsv))
            .ToList();

        var overall = SummarizeGroup("OVERALL", rows, isPhoneCsv);
        ComputeNoAckStats(rows, out int noAckSeconds, out int longestNoAckRun);
        ComputeFpsStats(rows, out int secondsAbove40Fps, out double medianFps);
        ComputeHostLoadStats(rows, isPhoneCsv, out double? firstLoad, out double? medianLoad, out double? maxLoad);
        var trafficClasses = new List<int>();
        if (isPhoneCsv)
        {
            for (int i = 0; i < rows.Count; i++)
            {
                if (rows[i].TrafficClass.HasValue && !trafficClasses.Contains(rows[i].TrafficClass!.Value))
                    trafficClasses.Add(rows[i].TrafficClass!.Value);
            }
        }
        return new OverallSummary(
            overall.SampleCount,
            overall.RttSampleCount,
            overall.P50RttMs,
            overall.P95RttMs,
            overall.P99RttMs,
            overall.LossPct,
            overall.LongestGapMs,
            overall.WatchdogEvents,
            perMinute,
            isPhoneCsv,
            noAckSeconds,
            longestNoAckRun,
            ComputeColumnP99(rows, static r => r.LongestGapColMs),
            ComputeColumnP99(rows, static r => r.SendGapMaxMs),
            ComputeColumnP99(rows, static r => r.AckGapMaxMs),
            ComputeColumnP99(rows, static r => r.AckSendGapMaxMs),
            secondsAbove40Fps,
            medianFps,
            firstLoad,
            medianLoad,
            maxLoad,
            trafficClasses);
    }

    private static OverallSummary EmptySummary(bool isPhoneCsv = false) =>
        new(0, 0, 0, 0, 0, 0, 0, 0, Array.Empty<MinuteSummary>(), IsPhoneCsv: isPhoneCsv);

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
        bool isPhoneCsv,
        out ParsedRow row)
    {
        string[] parts = line.Split(',');
        string minuteUtc;
        if (TryGetString(parts, columns, "timestamp_utc", out string tsRaw) &&
            DateTimeOffset.TryParse(tsRaw, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var ts))
        {
            minuteUtc = ts.UtcDateTime.ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture);
        }
        else if (isPhoneCsv)
        {
            minuteUtc = "ALL";
        }
        else
        {
            row = default;
            return false;
        }

        double? rttMs = TryGetDouble(parts, columns, isPhoneCsv ? "rtt_p50_ms" : "rtt_ms", out double rtt) && rtt > 0.0
            ? rtt
            : null;
        double? rttP95Ms = isPhoneCsv
            ? (TryGetDouble(parts, columns, "rtt_p95_ms", out double p95) && p95 > 0.0 ? p95 : rttMs)
            : rttMs;
        double? rttP99Ms = isPhoneCsv
            ? (TryGetDouble(parts, columns, "rtt_p99_ms", out double p99) && p99 > 0.0 ? p99 : rttMs)
            : rttMs;
        double? longestGapColMs = TryGetDouble(parts, columns, "longest_gap_ms", out double gap) ? gap : null;
        double gapMs = longestGapColMs ?? 0.0;
        double? sendGapMaxMs = TryGetDouble(parts, columns, "send_gap_max_ms", out double sg) ? sg : null;
        double? ackGapMaxMs = TryGetDouble(parts, columns, "ack_gap_max_ms", out double ag) ? ag : null;
        double? ackSendGapMaxMs = TryGetDouble(parts, columns, "ack_send_gap_max_ms", out double asg) ? asg : null;
        bool noAck = isPhoneCsv
            ? (TryGetLong(parts, columns, "acks_received", out long acksRx) ? acksRx == 0 : !rttMs.HasValue)
            : (TryGetLong(parts, columns, "acks_sent", out long acksTx) && acksTx == 0);
        double lossPct = TryGetDouble(parts, columns, "loss_pct", out double loss) ? loss : 0.0;

        long watchdog = TryGetLong(parts, columns, "watchdog_events", out long wd)
            ? wd
            : (gapMs >= watchdogGapThresholdMs ? 1L : 0L);

        double framesPerSec = TryGetDouble(parts, columns, isPhoneCsv ? "frames_per_s" : "frames_per_sec", out double fps) ? fps : 0.0;
        double? hostLoadPct = !isPhoneCsv && TryGetDouble(parts, columns, "host_load_pct", out double load) && load is >= 0.0 and <= 100.0
            ? load
            : null;
        int? trafficClass = isPhoneCsv && TryGetLong(parts, columns, "traffic_class", out long tc)
            ? (int)tc
            : null;

        row = new ParsedRow(
            minuteUtc,
            rttMs,
            rttP95Ms,
            rttP99Ms,
            lossPct,
            gapMs,
            watchdog,
            noAck,
            longestGapColMs,
            sendGapMaxMs,
            ackGapMaxMs,
            ackSendGapMaxMs,
            framesPerSec,
            hostLoadPct,
            trafficClass);
        return true;
    }

    private static MinuteSummary SummarizeGroup(string minuteUtc, List<ParsedRow> rows, bool isPhoneCsv)
    {
        var rtts = new List<double>(rows.Count);
        var p95s = isPhoneCsv ? new List<double>(rows.Count) : null;
        var p99s = isPhoneCsv ? new List<double>(rows.Count) : null;
        double lossSum = 0;
        double maxGap = 0;
        long watchdogSum = 0;

        for (int i = 0; i < rows.Count; i++)
        {
            if (rows[i].RttMs.HasValue) rtts.Add(rows[i].RttMs!.Value);
            if (p95s is not null && rows[i].RttP95Ms.HasValue) p95s.Add(rows[i].RttP95Ms!.Value);
            if (p99s is not null && rows[i].RttP99Ms.HasValue) p99s.Add(rows[i].RttP99Ms!.Value);
            lossSum += rows[i].LossPct;
            if (rows[i].LongestGapMs > maxGap)
                maxGap = rows[i].LongestGapMs;
            watchdogSum += rows[i].WatchdogEvents;
        }

        double[] rttArr = rtts.ToArray();
        double[]? p95Arr = p95s?.ToArray();
        double[]? p99Arr = p99s?.ToArray();
        Array.Sort(rttArr);
        if (p95Arr is not null) Array.Sort(p95Arr);
        if (p99Arr is not null) Array.Sort(p99Arr);
        ComputeFpsStats(rows, out _, out double medianFps);
        return new MinuteSummary(
            minuteUtc,
            rows.Count,
            rttArr.Length,
            Percentile(rttArr, 0.50),
            p95Arr is not null ? Percentile(p95Arr, 0.95) : Percentile(rttArr, 0.95),
            p99Arr is not null ? Percentile(p99Arr, 0.99) : Percentile(rttArr, 0.99),
            lossSum / rows.Count,
            maxGap,
            watchdogSum,
            medianFps);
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

    private static void ComputeNoAckStats(List<ParsedRow> rows, out int noAckSeconds, out int longestRun)
    {
        noAckSeconds = 0;
        longestRun = 0;
        int currentRun = 0;
        for (int i = 0; i < rows.Count; i++)
        {
            if (rows[i].NoAck)
            {
                noAckSeconds++;
                currentRun++;
                if (currentRun > longestRun)
                    longestRun = currentRun;
            }
            else
            {
                currentRun = 0;
            }
        }
    }

    private static double ComputeColumnP99(List<ParsedRow> rows, Func<ParsedRow, double?> selector)
    {
        var values = new List<double>(rows.Count);
        for (int i = 0; i < rows.Count; i++)
        {
            double? v = selector(rows[i]);
            if (v.HasValue)
                values.Add(v.Value);
        }
        if (values.Count == 0)
            return 0.0;
        double[] arr = values.ToArray();
        Array.Sort(arr);
        return Percentile(arr, 0.99);
    }

    private static void ComputeFpsStats(List<ParsedRow> rows, out int secondsAbove40Fps, out double medianFps)
    {
        secondsAbove40Fps = 0;
        var values = new double[rows.Count];
        for (int i = 0; i < rows.Count; i++)
        {
            double fps = rows[i].FramesPerSec;
            values[i] = fps;
            if (fps > 40.0)
                secondsAbove40Fps++;
        }
        Array.Sort(values);
        medianFps = Percentile(values, 0.50);
    }

    private static void ComputeHostLoadStats(
        List<ParsedRow> rows,
        bool isPhoneCsv,
        out double? firstLoad,
        out double? medianLoad,
        out double? maxLoad)
    {
        if (isPhoneCsv || rows.Count == 0)
        {
            firstLoad = null;
            medianLoad = null;
            maxLoad = null;
            return;
        }

        firstLoad = rows[0].HostLoadPct;
        var valid = new List<double>(rows.Count);
        for (int i = 0; i < rows.Count; i++)
        {
            if (rows[i].HostLoadPct.HasValue)
                valid.Add(rows[i].HostLoadPct!.Value);
        }

        if (valid.Count == 0)
        {
            medianLoad = null;
            maxLoad = null;
            return;
        }

        double[] arr = valid.ToArray();
        Array.Sort(arr);
        medianLoad = Percentile(arr, 0.50);
        maxLoad = arr[^1];
    }

    private readonly record struct ParsedRow(
        string MinuteUtc,
        double? RttMs,
        double? RttP95Ms,
        double? RttP99Ms,
        double LossPct,
        double LongestGapMs,
        long WatchdogEvents,
        bool NoAck,
        double? LongestGapColMs,
        double? SendGapMaxMs,
        double? AckGapMaxMs,
        double? AckSendGapMaxMs,
        double FramesPerSec,
        double? HostLoadPct,
        int? TrafficClass);
}
