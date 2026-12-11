using System.Globalization;
using System.Text;

namespace PhantomPad.Tools.StabilityLab;

public enum LabFaultKind
{
    SteadyFault,
    Blackout,
    HostRestart,
    NetworkSwitch,
}

public sealed record LabScenarioSpec(
    string Name,
    string SetupLabel,
    LabFaultKind Kind,
    double LossPercent = 0,
    int JitterMs = 0,
    double ReorderPercent = 0,
    double DuplicatePercent = 0,
    int BlackoutMs = 0,
    int SteadyRunMs = 1500,
    double ReconnectBudgetMs = 1500);

public sealed record LabRunMetrics(
    string DateUtc,
    string Setup,
    double DurationSec,
    double P50RttMs,
    double P95RttMs,
    double P99RttMs,
    double LossPct,
    double LongestGapMs,
    bool StuckButtonsDetected,
    bool NeutralizedOnWatchdog,
    double WatchdogNeutralLatencyMs,
    double ReconnectTimeMs,
    long MemoryGrowthBytes,
    int ExceptionCount);

public sealed record LabRunResult(LabScenarioSpec Spec, LabRunMetrics Metrics, bool Passed, string FailureReason);

public sealed record SoakAnomalyCounters(
    long StuckButtons,
    long UnhandledExceptions,
    long PadSubmitErrors,
    long UnexpectedDisconnects,
    long MemoryGrowthBytes)
{
    public long Total => StuckButtons + UnhandledExceptions + PadSubmitErrors + UnexpectedDisconnects;
}

public sealed record LabCliOptions(bool RunQuick, bool RunSoak, int SoakDurationSeconds, string? OutputPath);

public static class LabMatrix
{
    public static IReadOnlyList<LabScenarioSpec> FixedScenarios { get; } =
    [
        new("loss-0", "Lab (Noise IK, loss 0%)", LabFaultKind.SteadyFault, LossPercent: 0, ReconnectBudgetMs: 1500),
        new("loss-1", "Lab (Noise IK, loss 1%)", LabFaultKind.SteadyFault, LossPercent: 1, ReconnectBudgetMs: 1500),
        new("loss-5", "Lab (Noise IK, loss 5%)", LabFaultKind.SteadyFault, LossPercent: 5, ReconnectBudgetMs: 1500),
        new("loss-20", "Lab (Noise IK, loss 20%)", LabFaultKind.SteadyFault, LossPercent: 20, ReconnectBudgetMs: 1500),
        new("jitter-0", "Lab (Noise IK, jitter 0 ms)", LabFaultKind.SteadyFault, JitterMs: 0, ReconnectBudgetMs: 1500),
        new("jitter-20", "Lab (Noise IK, jitter 20 ms)", LabFaultKind.SteadyFault, JitterMs: 20, ReconnectBudgetMs: 1500),
        new("jitter-100", "Lab (Noise IK, jitter 100 ms)", LabFaultKind.SteadyFault, JitterMs: 100, ReconnectBudgetMs: 1500),
        new("blackout-0.3s", "Lab (Noise IK, blackout 0.3 s)", LabFaultKind.Blackout, BlackoutMs: 300, ReconnectBudgetMs: 1500),
        new("blackout-1.5s", "Lab (Noise IK, blackout 1.5 s)", LabFaultKind.Blackout, BlackoutMs: 1500, ReconnectBudgetMs: 3000),
        new("blackout-10s", "Lab (Noise IK, blackout 10 s)", LabFaultKind.Blackout, BlackoutMs: 10000, ReconnectBudgetMs: 3000),
        new("reorder-dup-5", "Lab (Noise IK, reorder 5% + dup 5%)", LabFaultKind.SteadyFault, ReorderPercent: 5, DuplicatePercent: 5, ReconnectBudgetMs: 1500),
        new("host-restart", "Lab (Noise IK, host restart)", LabFaultKind.HostRestart, ReconnectBudgetMs: 3500),
        new("network-switch", "Lab (Noise IK, network switch)", LabFaultKind.NetworkSwitch, ReconnectBudgetMs: 1500),
    ];
}

public static class LabAssertions
{
    public const double WatchdogNeutralBudgetMs = 350.0;
    public const long MaxMemoryGrowthBytes = 8L * 1024L * 1024L;
    public const long MaxSoakMemoryGrowthBytes = 16L * 1024L * 1024L;

    public static LabRunResult Evaluate(LabScenarioSpec spec, LabRunMetrics metrics)
    {
        ArgumentNullException.ThrowIfNull(spec);
        ArgumentNullException.ThrowIfNull(metrics);

        var failures = new List<string>();
        if (metrics.ExceptionCount > 0)
            failures.Add($"exceptions={metrics.ExceptionCount}");
        if (metrics.StuckButtonsDetected)
            failures.Add("stuck_buttons");
        if (!metrics.NeutralizedOnWatchdog)
            failures.Add("watchdog_not_neutral");
        else if (metrics.WatchdogNeutralLatencyMs > WatchdogNeutralBudgetMs)
            failures.Add($"watchdog_latency={metrics.WatchdogNeutralLatencyMs:F1}ms>{WatchdogNeutralBudgetMs:F0}ms");
        if (metrics.ReconnectTimeMs > spec.ReconnectBudgetMs)
            failures.Add($"reconnect={metrics.ReconnectTimeMs:F1}ms>{spec.ReconnectBudgetMs:F0}ms");
        if (metrics.MemoryGrowthBytes > MaxMemoryGrowthBytes)
            failures.Add($"mem_growth={metrics.MemoryGrowthBytes / (1024.0 * 1024.0):F2}MB");

        return new LabRunResult(spec, metrics, failures.Count == 0, string.Join("; ", failures));
    }

    public static bool EvaluateSoak(SoakAnomalyCounters counters, out string failureReason)
    {
        ArgumentNullException.ThrowIfNull(counters);
        var failures = new List<string>();
        if (counters.Total > 0)
            failures.Add($"anomalies={counters.Total} (stuck={counters.StuckButtons}, exc={counters.UnhandledExceptions}, pad={counters.PadSubmitErrors}, disc={counters.UnexpectedDisconnects})");
        if (counters.MemoryGrowthBytes > MaxSoakMemoryGrowthBytes)
            failures.Add($"mem_growth={counters.MemoryGrowthBytes / (1024.0 * 1024.0):F2}MB");
        failureReason = string.Join("; ", failures);
        return failures.Count == 0;
    }
}

public static class PerfTableFormatter
{
    public static string FormatTable(IReadOnlyList<LabRunResult> results)
    {
        ArgumentNullException.ThrowIfNull(results);
        var sb = new StringBuilder();
        sb.AppendLine("| Date | Setup | Duration | p50 RTT (ms) | p95 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |");
        sb.AppendLine("| --- | --- | --- | --- | --- | --- | --- | --- | --- |");

        foreach (LabRunResult r in results)
        {
            LabRunMetrics m = r.Metrics;
            string status = r.Passed ? "PASS" : $"FAIL ({r.FailureReason})";
            string duration = string.Create(CultureInfo.InvariantCulture, $"{m.DurationSec:F1}s");
            string p50 = m.P50RttMs > 0 ? string.Create(CultureInfo.InvariantCulture, $"{m.P50RttMs:F2}") : "n/a";
            string p95 = m.P95RttMs > 0 ? string.Create(CultureInfo.InvariantCulture, $"{m.P95RttMs:F2}") : "n/a";
            string p99 = m.P99RttMs > 0 ? string.Create(CultureInfo.InvariantCulture, $"{m.P99RttMs:F2}") : "n/a";
            string loss = string.Create(CultureInfo.InvariantCulture, $"{m.LossPct:F2}");
            string gap = string.Create(CultureInfo.InvariantCulture, $"{m.LongestGapMs:F2}");
            string notes = string.Create(
                CultureInfo.InvariantCulture,
                $"{status}; watchdog={m.WatchdogNeutralLatencyMs:F0}ms; reconnect={m.ReconnectTimeMs:F0}ms; mem={m.MemoryGrowthBytes / 1024.0:F0}KB");

            sb.AppendLine($"| {m.DateUtc} | {m.Setup} | {duration} | {p50} | {p95} | {p99} | {loss} | {gap} | {notes} |");
        }

        return sb.ToString();
    }
}

public static class LabCliParser
{
    public static bool TryParseArgs(string[] args, out LabCliOptions options, out string? error)
    {
        bool quick = false;
        bool soak = false;
        int soakSeconds = 1800;
        string? outPath = null;

        for (int i = 0; i < args.Length; i++)
        {
            switch (args[i])
            {
                case "--quick":
                    quick = true;
                    break;
                case "--soak":
                    soak = true;
                    break;
                case "--soak-seconds" when i + 1 < args.Length:
                    if (!int.TryParse(args[++i], NumberStyles.Integer, CultureInfo.InvariantCulture, out soakSeconds) || soakSeconds <= 0)
                    {
                        options = new LabCliOptions(false, false, 1800, null);
                        error = "Invalid --soak-seconds (> 0).";
                        return false;
                    }
                    break;
                case "--out" when i + 1 < args.Length:
                    outPath = args[++i];
                    break;
                default:
                    options = new LabCliOptions(false, false, 1800, null);
                    error = $"Unknown or incomplete argument: {args[i]}";
                    return false;
            }
        }

        if (!quick && !soak)
            quick = true;

        options = new LabCliOptions(quick, soak, soakSeconds, outPath);
        error = null;
        return true;
    }
}
