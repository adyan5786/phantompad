using PhantomPad.Core.Stats;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Stats;

public sealed class RollingStatsCsvLoggerTests : IDisposable
{
    private readonly string _tempDir = Path.Combine(Path.GetTempPath(), "PhantomPadTests", Guid.NewGuid().ToString("N"));

    public void Dispose()
    {
        if (Directory.Exists(_tempDir))
            Directory.Delete(_tempDir, recursive: true);
    }

    [Fact]
    public void Formatter_BuildsExpectedFileNameRowAndExpiredSelection()
    {
        var ts = new DateTimeOffset(2026, 12, 4, 10, 20, 30, 500, TimeSpan.Zero);
        Assert.Equal("stats-20261204.csv", StatsCsvFormatter.GetFileName(ts));

        var sample = new HostStatsSample(ts, 125, 2, 8.5, 500, 5, 1, 0.99, 18, 20, 51.25);
        Assert.Equal(
            "2026-12-04T10:20:30.500Z,125,2,8.50,500,5,1,0.99,18,20,51.25",
            StatsCsvFormatter.FormatRow(in sample));

        string[] files =
        [
            "stats-20261201.csv",
            "stats-20261202.csv",
            "stats-20261203.csv",
            "stats-20261204.csv",
            "stats-20261205.csv",
            "stats-20261206.csv",
            "stats-20261207.csv",
            "stats-20261208.csv",
            "stats-20261209.csv",
            "unrelated.txt",
        ];

        IReadOnlyList<string> expired = StatsCsvFormatter.SelectExpiredFiles(files, maxFiles: 7);
        Assert.Equal(2, expired.Count);
        Assert.Contains("stats-20261201.csv", expired);
        Assert.Contains("stats-20261202.csv", expired);
    }

    [Fact]
    public void DefaultLogDirectory_TargetsLocalAppDataPhantomPadLogs()
    {
        string dir = RollingStatsCsvLogger.GetDefaultLogDirectory();
        string expectedSuffix = Path.Combine("PhantomPad", "logs");
        Assert.EndsWith(expectedSuffix, dir, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public void WriteSample_CreatesDailyFile_AppendsRows_AndPrunesBeyondSevenFiles()
    {
        var clock = new FakeClock(new DateTimeOffset(2026, 12, 1, 12, 0, 0, TimeSpan.Zero));
        Directory.CreateDirectory(_tempDir);
        string unrelatedFile = Path.Combine(_tempDir, "notes.txt");
        File.WriteAllText(unrelatedFile, "keep");

        using (var logger = new RollingStatsCsvLogger(_tempDir, clock, maxFiles: 7))
        {
            for (int day = 0; day < 9; day++)
            {
                logger.WriteSample(new HostStatsSample(clock.UtcNow, 120 + day, 0, 8.0, (uint)(100 + day), 0, 0, 0.0, 10));
                if (day == 0)
                {
                    clock.Advance(TimeSpan.FromSeconds(1));
                    logger.WriteSample(new HostStatsSample(clock.UtcNow, 121, 1, 9.5, 200, 1, 0, 0.5, 11));
                }
                clock.Advance(TimeSpan.FromDays(1));
            }
        }

        string[] csvFiles = Directory.GetFiles(_tempDir, "stats-*.csv")
            .Select(Path.GetFileName)
            .OrderBy(static n => n, StringComparer.Ordinal)
            .ToArray()!;

        Assert.Equal(7, csvFiles.Length);
        Assert.Equal("stats-20261203.csv", csvFiles[0]);
        Assert.Equal("stats-20261209.csv", csvFiles[^1]);
        Assert.True(File.Exists(unrelatedFile));

        string[] dec03Lines = File.ReadAllLines(Path.Combine(_tempDir, "stats-20261203.csv"));
        Assert.Equal(2, dec03Lines.Length);
        Assert.Equal(StatsCsvFormatter.HeaderLine, dec03Lines[0]);
    }

    [Fact]
    public void IntervalGapTracker_TracksCountMaxGapAndResets()
    {
        var tracker = new IntervalGapTracker();
        tracker.Record(10 * TimeSpan.TicksPerMillisecond);
        tracker.Record(18 * TimeSpan.TicksPerMillisecond);
        tracker.Record(68 * TimeSpan.TicksPerMillisecond);
        tracker.Record(76 * TimeSpan.TicksPerMillisecond);

        Assert.Equal(4, tracker.TakeCountAndReset());
        Assert.Equal(50.0, tracker.TakeMaxGapMsAndReset(), 3);
        Assert.Equal(0, tracker.TakeCountAndReset());
        Assert.Equal(0.0, tracker.TakeMaxGapMsAndReset(), 3);

        tracker.Record(90 * TimeSpan.TicksPerMillisecond);
        Assert.Equal(1, tracker.TakeCountAndReset());
        Assert.Equal(14.0, tracker.TakeMaxGapMsAndReset(), 3);

        tracker.Reset();
        tracker.Record(200 * TimeSpan.TicksPerMillisecond);
        Assert.Equal(1, tracker.TakeCountAndReset());
        Assert.Equal(0.0, tracker.TakeMaxGapMsAndReset(), 3);
    }
}
