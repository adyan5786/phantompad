using System.Diagnostics;
using StatsSummary;
using Xunit;

namespace PhantomPad.Core.Tests.Stats;

public sealed class StatsSummaryTests
{
    [Fact]
    public void AnalyzeCsv_ComputesPercentilesLossGapWatchdogAndPerMinute()
    {
        string csv = string.Join(
            '\n',
            "timestamp_utc,frames_per_sec,stale_drops,longest_gap_ms,rx_received,rx_lost,rx_out_of_order,loss_pct,host_load_pct,rtt_ms,watchdog_events",
            "2026-12-04T04:00:01.000Z,125,0,10.00,125,0,0,0.00,5,4.00,0",
            "2026-12-04T04:00:30.000Z,125,0,12.00,125,1,0,0.80,6,8.00,0",
            "2026-12-04T04:01:05.000Z,120,1,300.00,120,2,0,1.64,7,20.00,1",
            "2026-12-04T04:01:45.000Z,125,0,15.00,125,0,0,0.00,5,12.00,0");

        OverallSummary summary = StatsAnalyzer.AnalyzeCsv(csv);

        Assert.Equal(4, summary.SampleCount);
        Assert.Equal(10.0, summary.P50RttMs, 2);
        Assert.True(summary.P95RttMs >= 18.0);
        Assert.True(summary.P99RttMs >= 19.0);
        Assert.Equal(0.61, summary.LossPct, 2);
        Assert.Equal(300.0, summary.LongestGapMs, 2);
        Assert.Equal(1, summary.WatchdogEvents);

        Assert.Equal(2, summary.PerMinute.Count);
        Assert.Equal("2026-12-04 04:00", summary.PerMinute[0].MinuteUtc);
        Assert.Equal(2, summary.PerMinute[0].SampleCount);
        Assert.Equal(0, summary.PerMinute[0].WatchdogEvents);

        Assert.Equal("2026-12-04 04:01", summary.PerMinute[1].MinuteUtc);
        Assert.Equal(2, summary.PerMinute[1].SampleCount);
        Assert.Equal(300.0, summary.PerMinute[1].LongestGapMs, 2);
        Assert.Equal(1, summary.PerMinute[1].WatchdogEvents);
    }

    [Fact]
    public void AnalyzeCsv_ParsesPhoneStatsCsvRttPercentiles()
    {
        string csv = string.Join(
            '\n',
            "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s",
            "2026-12-04T04:00:01.000Z,4.00,8.00,12.00,0.50,0.00,125",
            "2026-12-04T04:00:02.000Z,6.00,10.00,16.00,0.75,0.50,125");

        OverallSummary summary = StatsAnalyzer.AnalyzeCsv(csv);

        Assert.Equal(2, summary.SampleCount);
        Assert.Equal(2, summary.RttSampleCount);
        Assert.Equal(5.0, summary.P50RttMs, 2);
        Assert.True(summary.P95RttMs >= 9.5);
        Assert.True(summary.P99RttMs >= 15.5);
        Assert.Equal(0.25, summary.LossPct, 2);
    }

    [Fact]
    public void AnalyzeCsv_PhoneCsvIgnoresEmptyRttCellsAndCountsRttSamples()
    {
        string csv = string.Join(
            '\n',
            "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s",
            "2026-12-04T04:00:01.000Z,,,,,0.00,0",
            "2026-12-04T04:00:02.000Z,4.00,8.00,12.00,0.50,0.00,125",
            "2026-12-04T04:00:03.000Z,,,,,0.00,0",
            "2026-12-04T04:00:04.000Z,6.00,10.00,16.00,0.75,0.50,125");

        OverallSummary summary = StatsAnalyzer.AnalyzeCsv(csv);

        Assert.Equal(4, summary.SampleCount);
        Assert.Equal(2, summary.RttSampleCount);
        Assert.Equal(5.0, summary.P50RttMs, 2);
        Assert.Equal(9.9, summary.P95RttMs, 2);
        Assert.Equal(15.96, summary.P99RttMs, 2);
        Assert.Equal(2, summary.PerMinute[0].RttSampleCount);
    }

    [Fact]
    public void ConsoleTool_RunsOnGeneratedSampleCsv()
    {
        string tempCsv = Path.Combine(Path.GetTempPath(), $"phantompad-stats-{Guid.NewGuid():N}.csv");
        try
        {
            File.WriteAllText(
                tempCsv,
                string.Join(
                    Environment.NewLine,
                    "timestamp_utc,frames_per_sec,stale_drops,longest_gap_ms,rx_received,rx_lost,rx_out_of_order,loss_pct,host_load_pct,rtt_ms,watchdog_events",
                    "2026-12-04T04:00:01.000Z,125,0,10.00,125,0,0,0.00,5,5.00,0",
                    "2026-12-04T04:00:10.000Z,125,0,260.00,124,1,0,0.80,6,15.00,1"));

            string exePath = Path.Combine(AppContext.BaseDirectory, "StatsSummary.dll");
            var psi = new ProcessStartInfo("dotnet", $"\"{exePath}\" \"{tempCsv}\"")
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false
            };

            using Process proc = Process.Start(psi)!;
            string stdout = proc.StandardOutput.ReadToEnd();
            string stderr = proc.StandardError.ReadToEnd();
            proc.WaitForExit(10_000);

            Assert.True(proc.ExitCode == 0, $"StatsSummary failed ({proc.ExitCode}): {stderr}");
            Assert.Contains("Overall:", stdout);
            Assert.Contains("Per-minute (UTC):", stdout);
            Assert.Contains("watchdog=1", stdout);
        }
        finally
        {
            if (File.Exists(tempCsv))
                File.Delete(tempCsv);
        }
    }

    [Fact]
    public void AnalyzeCsv_TreatsZeroOrNegativeRttAsNoSample()
    {
        string csv = string.Join(
            '\n',
            "timestamp_utc,frames_per_sec,stale_drops,longest_gap_ms,rx_received,rx_lost,rx_out_of_order,loss_pct,host_load_pct,rtt_ms,watchdog_events",
            "2026-12-04T04:00:01.000Z,125,0,10.00,125,0,0,0.00,5,0.00,0",
            "2026-12-04T04:00:02.000Z,125,0,10.00,125,0,0,0.00,5,-2.50,0",
            "2026-12-04T04:00:03.000Z,125,0,10.00,125,0,0,0.00,5,6.00,0");

        OverallSummary summary = StatsAnalyzer.AnalyzeCsv(csv);

        Assert.Equal(3, summary.SampleCount);
        Assert.Equal(1, summary.RttSampleCount);
        Assert.Equal(6.0, summary.P50RttMs, 2);
        Assert.Equal(6.0, summary.P95RttMs, 2);
        Assert.Equal(6.0, summary.P99RttMs, 2);
    }

    [Fact]
    public void ConsoleTool_PhoneCsvPrintsNaForHostOnlyFields()
    {
        string tempCsv = Path.Combine(Path.GetTempPath(), $"phantompad-phone-stats-{Guid.NewGuid():N}.csv");
        try
        {
            File.WriteAllText(
                tempCsv,
                string.Join(
                    Environment.NewLine,
                    "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s",
                    "2026-12-04T04:00:01.000Z,4.00,8.00,12.00,0.50,0.00,125"));

            string exePath = Path.Combine(AppContext.BaseDirectory, "StatsSummary.dll");
            var psi = new ProcessStartInfo("dotnet", $"\"{exePath}\" \"{tempCsv}\"")
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false
            };

            using Process proc = Process.Start(psi)!;
            string stdout = proc.StandardOutput.ReadToEnd();
            string stderr = proc.StandardError.ReadToEnd();
            proc.WaitForExit(10_000);

            Assert.True(proc.ExitCode == 0, $"StatsSummary failed ({proc.ExitCode}): {stderr}");
            Assert.Contains("longest_gap=n/a watchdog=n/a", stdout);
            Assert.DoesNotContain("longest_gap=0.00ms", stdout);
        }
        finally
        {
            if (File.Exists(tempCsv))
                File.Delete(tempCsv);
        }
    }

    [Fact]
    public void AnalyzeCsv_ComputesNoAckRunsAndGapP99_ForPhoneAndHostCsv()
    {
        string phoneCsv = string.Join(
            '\n',
            "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s,acks_received,send_gap_max_ms,ack_gap_max_ms",
            "2026-12-04T04:00:01.000Z,4.00,8.00,12.00,0.50,0.00,125,20,8.00,50.00",
            "2026-12-04T04:00:02.000Z,,,,,0.00,125,0,10.00,0.00",
            "2026-12-04T04:00:03.000Z,,,,,0.00,125,0,12.00,0.00",
            "2026-12-04T04:00:04.000Z,6.00,10.00,16.00,0.75,0.50,125,18,14.00,200.00",
            "2026-12-04T04:00:05.000Z,,,,,0.00,125,0,16.00,0.00");

        OverallSummary phoneSummary = StatsAnalyzer.AnalyzeCsv(phoneCsv);
        Assert.Equal(3, phoneSummary.NoAckSeconds);
        Assert.Equal(2, phoneSummary.LongestNoAckRunSeconds);
        Assert.True(phoneSummary.P99SendGapMaxMs >= 15.8);
        Assert.True(phoneSummary.P99AckGapMaxMs >= 194.0);

        string hostCsv = string.Join(
            '\n',
            "timestamp_utc,frames_per_sec,stale_drops,longest_gap_ms,rx_received,rx_lost,rx_out_of_order,loss_pct,host_load_pct,acks_sent,ack_send_gap_max_ms",
            "2026-12-04T04:00:01.000Z,125,0,10.00,125,0,0,0.00,5,20,50.00",
            "2026-12-04T04:00:02.000Z,0,0,1000.00,125,0,0,0.00,5,0,0.00",
            "2026-12-04T04:00:03.000Z,0,0,1000.00,125,0,0,0.00,5,0,0.00",
            "2026-12-04T04:00:04.000Z,0,0,1000.00,125,0,0,0.00,5,0,0.00",
            "2026-12-04T04:00:05.000Z,125,0,12.00,250,0,0,0.00,5,19,55.00");

        OverallSummary hostSummary = StatsAnalyzer.AnalyzeCsv(hostCsv);
        Assert.Equal(3, hostSummary.NoAckSeconds);
        Assert.Equal(3, hostSummary.LongestNoAckRunSeconds);
        Assert.True(hostSummary.P99LongestGapMs >= 990.0);
        Assert.True(hostSummary.P99AckSendGapMaxMs >= 54.0);
    }

    [Fact]
    public void ConsoleTool_PrintsNoAckAndGapP99()
    {
        string tempCsv = Path.Combine(Path.GetTempPath(), $"phantompad-attr-{Guid.NewGuid():N}.csv");
        try
        {
            File.WriteAllText(
                tempCsv,
                string.Join(
                    Environment.NewLine,
                    "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s,acks_received,send_gap_max_ms,ack_gap_max_ms",
                    "2026-12-04T04:00:01.000Z,,,,,0.00,125,0,12.00,0.00",
                    "2026-12-04T04:00:02.000Z,5.00,9.00,12.00,0.50,0.00,125,20,8.00,52.00"));

            string exePath = Path.Combine(AppContext.BaseDirectory, "StatsSummary.dll");
            var psi = new ProcessStartInfo("dotnet", $"\"{exePath}\" \"{tempCsv}\"")
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false
            };

            using Process proc = Process.Start(psi)!;
            string stdout = proc.StandardOutput.ReadToEnd();
            string stderr = proc.StandardError.ReadToEnd();
            proc.WaitForExit(10_000);

            Assert.True(proc.ExitCode == 0, $"StatsSummary failed ({proc.ExitCode}): {stderr}");
            Assert.Contains("No-ACK seconds: 1 (longest run: 1s)", stdout);
            Assert.Contains("Gap p99: send=", stdout);
            Assert.Contains("ack=", stdout);
        }
        finally
        {
            if (File.Exists(tempCsv))
                File.Delete(tempCsv);
        }
    }

    [Fact]
    public void AnalyzeCsv_TrimsIdleHostRows_ReportsFpsAndHandlesFirstSample255Load()
    {
        string csv = string.Join(
            '\n',
            "timestamp_utc,frames_per_sec,stale_drops,longest_gap_ms,rx_received,rx_lost,rx_out_of_order,loss_pct,host_load_pct,rtt_ms,watchdog_events",
            "2026-12-04T04:00:00.000Z,0,0,0.00,0,0,0,0.00,255,0.00,0",
            "2026-12-04T04:00:01.000Z,125,0,10.00,125,0,0,0.00,255,4.00,0",
            "2026-12-04T04:00:02.000Z,0,0,1000.00,125,0,0,0.00,4,0.00,1",
            "2026-12-04T04:00:03.000Z,120,0,12.00,245,0,0,0.00,6,6.00,0",
            "2026-12-04T04:00:04.000Z,125,0,8.00,370,0,0,0.00,8,5.00,0",
            "2026-12-04T04:00:05.000Z,0,0,0.00,370,0,0,0.00,3,0.00,0");

        OverallSummary summary = StatsAnalyzer.AnalyzeCsv(csv);

        Assert.Equal(4, summary.SampleCount);
        Assert.Equal(3, summary.SecondsAbove40Fps);
        Assert.Equal(122.5, summary.MedianFramesPerSec, 1);
        Assert.Null(summary.FirstHostLoadPct);
        Assert.Equal(6.0, summary.MedianHostLoadPct!.Value, 1);
        Assert.Equal(8.0, summary.MaxHostLoadPct!.Value, 1);

        string tempCsv = Path.Combine(Path.GetTempPath(), $"phantompad-trim-{Guid.NewGuid():N}.csv");
        try
        {
            File.WriteAllText(tempCsv, csv);
            string exePath = Path.Combine(AppContext.BaseDirectory, "StatsSummary.dll");
            var psi = new ProcessStartInfo("dotnet", $"\"{exePath}\" \"{tempCsv}\"")
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false
            };

            using Process proc = Process.Start(psi)!;
            string stdout = proc.StandardOutput.ReadToEnd();
            proc.WaitForExit(10_000);

            Assert.Equal(0, proc.ExitCode);
            Assert.Contains("FPS: median=122.5 (>40fps: 3s)", stdout);
            Assert.Contains("Host load: first=n/a median=6% max=8%", stdout);
            Assert.Contains("2026-12-04 04:00: n=4 (rtt_n=3) fps=122.5", stdout);
        }
        finally
        {
            if (File.Exists(tempCsv))
                File.Delete(tempCsv);
        }
    }

    [Fact]
    public void ConsoleTool_PhoneCsvPrintsTrafficClassAndPerMinuteMedianFps()
    {
        string tempCsv = Path.Combine(Path.GetTempPath(), $"phantompad-tc-{Guid.NewGuid():N}.csv");
        try
        {
            File.WriteAllText(
                tempCsv,
                string.Join(
                    Environment.NewLine,
                    "timestamp_utc,rtt_p50_ms,rtt_p95_ms,rtt_p99_ms,jitter_ms,loss_pct,frames_per_s,acks_received,send_gap_max_ms,ack_gap_max_ms,traffic_class",
                    "2026-12-04T04:00:01.000Z,4.00,8.00,12.00,0.50,0.00,125,20,8.00,50.00,184",
                    "2026-12-04T04:01:01.000Z,5.00,9.00,14.00,0.60,0.00,60,20,16.00,50.00,184"));

            string exePath = Path.Combine(AppContext.BaseDirectory, "StatsSummary.dll");
            var psi = new ProcessStartInfo("dotnet", $"\"{exePath}\" \"{tempCsv}\"")
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false
            };

            using Process proc = Process.Start(psi)!;
            string stdout = proc.StandardOutput.ReadToEnd();
            proc.WaitForExit(10_000);

            Assert.Equal(0, proc.ExitCode);
            Assert.Contains("Traffic class: 184", stdout);
            Assert.Contains("2026-12-04 04:00: n=1 (rtt_n=1) fps=125.0", stdout);
            Assert.Contains("2026-12-04 04:01: n=1 (rtt_n=1) fps=60.0", stdout);
        }
        finally
        {
            if (File.Exists(tempCsv))
                File.Delete(tempCsv);
        }
    }
}
