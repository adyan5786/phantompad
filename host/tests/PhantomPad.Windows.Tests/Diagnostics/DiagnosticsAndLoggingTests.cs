using System.IO.Compression;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Windows.Diagnostics;
using PhantomPad.Windows.Logging;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Settings;
using Xunit;

namespace PhantomPad.Windows.Tests.Diagnostics;

public sealed class DiagnosticsAndLoggingTests : IDisposable
{
    private readonly string _tempRoot;

    public DiagnosticsAndLoggingTests()
    {
        _tempRoot = Path.Combine(Path.GetTempPath(), "PhantomPadTests", Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(_tempRoot);
    }

    public void Dispose()
    {
        try
        {
            if (Directory.Exists(_tempRoot))
                Directory.Delete(_tempRoot, recursive: true);
        }
        catch
        {
        }
    }

    [Fact]
    public void RollingFileLogger_RollsDailyAndRetainsSevenFiles()
    {
        string logDir = Path.Combine(_tempRoot, "logs");
        var clock = new MutableTestClock(new DateTimeOffset(2026, 12, 1, 10, 0, 0, TimeSpan.Zero));

        using (var logger = new RollingFileLogger(logDir, clock, maxFiles: 7))
        {
            for (int day = 0; day < 9; day++)
            {
                logger.Info("Host", $"Day {day} started");
                clock.Advance(TimeSpan.FromDays(1));
            }
        }

        string[] files = Directory.GetFiles(logDir, "phantompad-*.log");
        Assert.Equal(7, files.Length);
        Assert.Contains(files, f => Path.GetFileName(f) == "phantompad-20261209.log");
        Assert.DoesNotContain(files, f => Path.GetFileName(f) == "phantompad-20261201.log");
        Assert.DoesNotContain(files, f => Path.GetFileName(f) == "phantompad-20261202.log");
    }

    [Fact]
    public void RollingFileLogger_WritesPlainStartAndStopMarkers_WithVersionAndPid_AndNoSecrets()
    {
        string logDir = Path.Combine(_tempRoot, "marker-logs");
        var clock = new MutableTestClock(new DateTimeOffset(2026, 12, 26, 12, 0, 0, TimeSpan.Zero));
        const string version = "1.0.0";
        const int pid = 4242;

        using (var logger = new RollingFileLogger(logDir, clock))
        {
            logger.WriteStartMarker(version, pid);
            logger.WriteStopMarker(version, pid);
        }

        string logFile = Path.Combine(logDir, "phantompad-20261226.log");
        string[] lines = File.ReadAllLines(logFile);
        Assert.Equal(2, lines.Length);
        Assert.Equal("--- PhantomPad start v1.0.0 pid=4242 ---", lines[0]);
        Assert.Equal("--- PhantomPad stop v1.0.0 pid=4242 ---", lines[1]);

        foreach (string line in lines)
        {
            if (!string.IsNullOrEmpty(Environment.UserName))
                Assert.DoesNotContain(Environment.UserName, line, StringComparison.OrdinalIgnoreCase);
            if (!string.IsNullOrEmpty(Environment.MachineName))
                Assert.DoesNotContain(Environment.MachineName, line, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("key", line, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("pair", line, StringComparison.OrdinalIgnoreCase);
        }
    }

    [Fact]
    public void DiagnosticsBundle_WithoutWifiAdapter_WritesNotApplicableInNetworkCheck()
    {
        string zipPath = Path.Combine(_tempRoot, "out", "diag-nowifi.zip");
        DiagnosticsBundleResult result = DiagnosticsBundleBuilder.CreateBundle(new DiagnosticsBundleOptions
        {
            LogsDirectory = Path.Combine(_tempRoot, "empty-logs"),
            StatsDirectory = Path.Combine(_tempRoot, "empty-stats"),
            OutputZipPath = zipPath,
            DriverStatusProvider = static () => "ViGEmBus: Installed and accessible",
            NetworkCheckProvider = static () => new NetworkCheckResult(
                new[]
                {
                    new NetworkAdapterInfo(4, "{eth}", "Ethernet", "Realtek PCIe GbE", "192.168.1.20", NetworkAdapterType.Ethernet, NetworkCategory.Private, true),
                },
                WifiPowerSaveState.MaximumPerformance,
                WifiBand.Unknown,
                Array.Empty<string>()),
        });

        using var archive = ZipFile.OpenRead(result.ZipPath);
        ZipArchiveEntry? entry = archive.GetEntry("network-check.txt");
        Assert.NotNull(entry);
        using var reader = new StreamReader(entry.Open());
        string content = reader.ReadToEnd();
        Assert.Contains($"Wi-Fi Power Save: {NetworkInfo.NotApplicableNoWifi}", content, StringComparison.Ordinal);
        Assert.Contains($"Wi-Fi Band: {NetworkInfo.NotApplicableNoWifi}", content, StringComparison.Ordinal);
        Assert.Contains($"Wi-Fi Radio Type: {NetworkInfo.NotApplicableNoWifi}", content, StringComparison.Ordinal);
        Assert.DoesNotContain("MaximumPerformance", content, StringComparison.Ordinal);
        Assert.DoesNotContain("Unknown", content, StringComparison.Ordinal);
    }

    [Fact]
    public void DiagnosticsBundle_IncludesExpectedFiles_AndExcludesKeyMaterialAndSettingsSecrets()
    {
        string baseDir = Path.Combine(_tempRoot, "appdata");
        string logsDir = Path.Combine(baseDir, "logs");
        string statsDir = Path.Combine(baseDir, "stats");
        Directory.CreateDirectory(logsDir);
        Directory.CreateDirectory(statsDir);

        const string secretIdentityBlob = "SECRET_PRIVATE_KEY_MATERIAL_9f8e7d6c5b4a";
        const string secretTrustedBlob = "SECRET_TRUSTED_SHARED_KEY_1234567890ab";
        const string secretSettingsToken = "SECRET_SETTINGS_TOKEN_xyz";

        // Place sensitive files in logs, stats, and parent dir to ensure allowlist never grabs them.
        File.WriteAllText(Path.Combine(baseDir, "identity.json"), secretIdentityBlob);
        File.WriteAllText(Path.Combine(baseDir, "trusted.json"), secretTrustedBlob);
        File.WriteAllText(Path.Combine(baseDir, "settings.json"), secretSettingsToken);
        File.WriteAllText(Path.Combine(logsDir, "identity.json"), secretIdentityBlob);
        File.WriteAllText(Path.Combine(logsDir, "host.key"), secretIdentityBlob);
        File.WriteAllText(Path.Combine(statsDir, "trusted.json.corrupt"), secretTrustedBlob);

        File.WriteAllText(Path.Combine(logsDir, "phantompad-20261213.log"), "2026-12-13T00:00:00.000Z [INFO] [Runtime] Listening started");
        File.WriteAllText(Path.Combine(statsDir, "stats-20261213.csv"), "timestamp_utc,frames_per_sec\n2026-12-13T00:00:00.000Z,125");

        string zipPath = Path.Combine(_tempRoot, "out", "diag.zip");
        var settings = new HostSettings
        {
            Port = 26760,
            HostName = secretSettingsToken,
            AllowPublic = false,
            StartWithWindows = true,
            SuspendGraceSec = 15,
            IdleGraceSec = 15,
            LinkLostGraceSec = 20,
            TapHoldMs = 30,
        };

        DiagnosticsBundleResult result = DiagnosticsBundleBuilder.CreateBundle(new DiagnosticsBundleOptions
        {
            LogsDirectory = logsDir,
            StatsDirectory = statsDir,
            OutputZipPath = zipPath,
            Settings = settings,
            DriverStatusProvider = static () => "ViGEmBus: Installed and accessible",
            NetworkCheckProvider = static () => new NetworkCheckResult(
                new[]
                {
                    new NetworkAdapterInfo(7, "{id}", "Wi-Fi", "Test Wi-Fi", "192.168.1.50", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
                },
                WifiPowerSaveState.MaximumPerformance,
                WifiBand.Band5GHz,
                Array.Empty<string>()),
        });

        Assert.True(File.Exists(result.ZipPath));
        Assert.Contains("versions.txt", result.Entries);
        Assert.Contains("driver-status.txt", result.Entries);
        Assert.Contains("network-check.txt", result.Entries);
        Assert.Contains("settings-summary.txt", result.Entries);
        Assert.Contains("logs/phantompad-20261213.log", result.Entries);
        Assert.Contains("stats/stats-20261213.csv", result.Entries);

        using var archive = ZipFile.OpenRead(result.ZipPath);
        foreach (ZipArchiveEntry entry in archive.Entries)
        {
            Assert.DoesNotContain("identity.json", entry.FullName, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("trusted.json", entry.FullName, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("settings.json", entry.FullName, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain(".key", entry.FullName, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain(".corrupt", entry.FullName, StringComparison.OrdinalIgnoreCase);

            using var reader = new StreamReader(entry.Open());
            string content = reader.ReadToEnd();
            Assert.DoesNotContain(secretIdentityBlob, content, StringComparison.Ordinal);
            Assert.DoesNotContain(secretTrustedBlob, content, StringComparison.Ordinal);
            Assert.DoesNotContain(secretSettingsToken, content, StringComparison.Ordinal);
        }
    }

    private sealed class MutableTestClock : IClock
    {
        private DateTimeOffset _utcNow;

        public MutableTestClock(DateTimeOffset start) => _utcNow = start;

        public DateTimeOffset UtcNow => _utcNow;

        public void Advance(TimeSpan delta) => _utcNow = _utcNow.Add(delta);

        public IDisposable Schedule(TimeSpan delay, Action callback) => NoopDisposable.Instance;

        private sealed class NoopDisposable : IDisposable
        {
            public static readonly NoopDisposable Instance = new();
            public void Dispose() { }
        }
    }
}
