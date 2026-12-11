using PhantomPad.Tools.StabilityLab;
using Xunit;

namespace PhantomPad.Core.Tests.Stats;

public sealed class StabilityLabTests
{
    [Fact]
    public void FixedMatrix_HasAll13RequiredScenarios()
    {
        var names = LabMatrix.FixedScenarios.Select(s => s.Name).ToHashSet(StringComparer.Ordinal);
        Assert.Equal(13, LabMatrix.FixedScenarios.Count);
        Assert.Contains("loss-0", names);
        Assert.Contains("loss-1", names);
        Assert.Contains("loss-5", names);
        Assert.Contains("loss-20", names);
        Assert.Contains("jitter-0", names);
        Assert.Contains("jitter-20", names);
        Assert.Contains("jitter-100", names);
        Assert.Contains("blackout-0.3s", names);
        Assert.Contains("blackout-1.5s", names);
        Assert.Contains("blackout-10s", names);
        Assert.Contains("reorder-dup-5", names);
        Assert.Contains("host-restart", names);
        Assert.Contains("network-switch", names);
    }

    [Fact]
    public void LabAssertions_PassesHealthyRun_AndFailsEachViolation()
    {
        var spec = LabMatrix.FixedScenarios[0];
        var healthy = new LabRunMetrics("2026-12-11", spec.SetupLabel, 2.5, 1.2, 2.5, 4.0, 0.0, 12.0, false, true, 250.0, 120.0, 512_000, 0);
        Assert.True(LabAssertions.Evaluate(spec, healthy).Passed);

        Assert.False(LabAssertions.Evaluate(spec, healthy with { StuckButtonsDetected = true }).Passed);
        Assert.False(LabAssertions.Evaluate(spec, healthy with { NeutralizedOnWatchdog = false }).Passed);
        Assert.False(LabAssertions.Evaluate(spec, healthy with { WatchdogNeutralLatencyMs = 400.0 }).Passed);
        Assert.False(LabAssertions.Evaluate(spec, healthy with { ReconnectTimeMs = 1600.0 }).Passed);
        Assert.False(LabAssertions.Evaluate(spec, healthy with { MemoryGrowthBytes = 10L * 1024 * 1024 }).Passed);
        Assert.False(LabAssertions.Evaluate(spec, healthy with { ExceptionCount = 1 }).Passed);
    }

    [Fact]
    public void EvaluateSoak_RequiresZeroAnomaliesAndBoundedMemory()
    {
        Assert.True(LabAssertions.EvaluateSoak(new SoakAnomalyCounters(0, 0, 0, 0, 1024 * 1024), out _));
        Assert.False(LabAssertions.EvaluateSoak(new SoakAnomalyCounters(1, 0, 0, 0, 0), out _));
        Assert.False(LabAssertions.EvaluateSoak(new SoakAnomalyCounters(0, 0, 0, 0, 20L * 1024 * 1024), out _));
    }

    [Fact]
    public void PerfTableFormatter_MatchesPerfMdHeaderAndFormatsRows()
    {
        var spec = LabMatrix.FixedScenarios[2];
        var metrics = new LabRunMetrics("2026-12-11", spec.SetupLabel, 3.1, 2.34, 5.67, 8.90, 5.12, 24.50, false, true, 252.0, 310.0, 262_144, 0);
        string table = PerfTableFormatter.FormatTable([LabAssertions.Evaluate(spec, metrics)]);

        Assert.Contains("| Date | Setup | Duration | p50 RTT (ms) | p95 RTT (ms) | p99 RTT (ms) | Loss (%) | Longest Gap (ms) | Notes |", table);
        Assert.Contains("| 2026-12-11 | Lab (Noise IK, loss 5%) | 3.1s | 2.34 | 5.67 | 8.90 | 5.12 | 24.50 | PASS;", table);
    }

    [Fact]
    public void LabCliParser_ParsesFlagsAndRejectsBadInputWithoutThrowing()
    {
        Assert.True(LabCliParser.TryParseArgs([], out LabCliOptions defOpts, out _));
        Assert.True(defOpts.RunQuick);
        Assert.False(defOpts.RunSoak);
        Assert.Equal(1800, defOpts.SoakDurationSeconds);

        Assert.True(LabCliParser.TryParseArgs(["--soak", "--soak-seconds", "120", "--out", "out.md"], out LabCliOptions soakOpts, out _));
        Assert.False(soakOpts.RunQuick);
        Assert.True(soakOpts.RunSoak);
        Assert.Equal(120, soakOpts.SoakDurationSeconds);
        Assert.Equal("out.md", soakOpts.OutputPath);

        Assert.False(LabCliParser.TryParseArgs(["--soak-seconds", "0"], out _, out _));
        Assert.False(LabCliParser.TryParseArgs(["--unknown"], out _, out _));
    }
}
