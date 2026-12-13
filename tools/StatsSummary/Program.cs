using System.Globalization;
using StatsSummary;

if (args.Length < 1)
{
    Console.Error.WriteLine("Usage: StatsSummary <path-to-stats.csv>");
    return 1;
}

string path = args[0];
if (!File.Exists(path))
{
    Console.Error.WriteLine($"File not found: {path}");
    return 1;
}

string content = File.ReadAllText(path);
OverallSummary summary = StatsAnalyzer.AnalyzeCsv(content);

Console.WriteLine($"Samples: {summary.SampleCount} (RTT samples: {summary.RttSampleCount})");
string overallHostFields = summary.IsPhoneCsv
    ? "longest_gap=n/a watchdog=n/a"
    : string.Create(CultureInfo.InvariantCulture, $"longest_gap={summary.LongestGapMs:F2}ms watchdog={summary.WatchdogEvents}");
Console.WriteLine(string.Create(
    CultureInfo.InvariantCulture,
    $"Overall: p50={summary.P50RttMs:F2}ms p95={summary.P95RttMs:F2}ms p99={summary.P99RttMs:F2}ms (n={summary.RttSampleCount}) loss={summary.LossPct:F2}% {overallHostFields}"));
string gapP99Fields = summary.IsPhoneCsv
    ? string.Create(CultureInfo.InvariantCulture, $"send={summary.P99SendGapMaxMs:F2}ms ack={summary.P99AckGapMaxMs:F2}ms")
    : string.Create(CultureInfo.InvariantCulture, $"rx={summary.P99LongestGapMs:F2}ms ack_send={summary.P99AckSendGapMaxMs:F2}ms");
Console.WriteLine(string.Create(
    CultureInfo.InvariantCulture,
    $"No-ACK seconds: {summary.NoAckSeconds} (longest run: {summary.LongestNoAckRunSeconds}s) | Gap p99: {gapP99Fields}"));
Console.WriteLine(string.Create(
    CultureInfo.InvariantCulture,
    $"FPS: median={summary.MedianFramesPerSec:F1} (>40fps: {summary.SecondsAbove40Fps}s)"));
if (summary.IsPhoneCsv)
{
    string tc = summary.TrafficClasses is { Count: > 0 } ? string.Join(",", summary.TrafficClasses) : "n/a";
    Console.WriteLine($"Traffic class: {tc}");
}
else
{
    string firstLoad = summary.FirstHostLoadPct.HasValue ? $"{summary.FirstHostLoadPct.Value:F0}%" : "n/a";
    string medianLoad = summary.MedianHostLoadPct.HasValue ? $"{summary.MedianHostLoadPct.Value:F0}%" : "n/a";
    string maxLoad = summary.MaxHostLoadPct.HasValue ? $"{summary.MaxHostLoadPct.Value:F0}%" : "n/a";
    Console.WriteLine($"Host load: first={firstLoad} median={medianLoad} max={maxLoad}");
}

Console.WriteLine("Per-minute (UTC):");
foreach (MinuteSummary m in summary.PerMinute)
{
    string minuteHostFields = summary.IsPhoneCsv
        ? "longest_gap=n/a watchdog=n/a"
        : string.Create(CultureInfo.InvariantCulture, $"longest_gap={m.LongestGapMs:F2}ms watchdog={m.WatchdogEvents}");
    Console.WriteLine(string.Create(
        CultureInfo.InvariantCulture,
        $"  {m.MinuteUtc}: n={m.SampleCount} (rtt_n={m.RttSampleCount}) fps={m.MedianFramesPerSec:F1} p50={m.P50RttMs:F2}ms p95={m.P95RttMs:F2}ms p99={m.P99RttMs:F2}ms loss={m.LossPct:F2}% {minuteHostFields}"));
}

return 0;
