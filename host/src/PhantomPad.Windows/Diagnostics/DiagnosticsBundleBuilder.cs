using System.Globalization;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Windows.Logging;
using PhantomPad.Windows.Network;
using PhantomPad.Windows.Settings;

namespace PhantomPad.Windows.Diagnostics;

public sealed record DiagnosticsBundleOptions
{
    public string? LogsDirectory { get; init; }
    public string? StatsDirectory { get; init; }
    public string? OutputZipPath { get; init; }
    public HostSettings? Settings { get; init; }
    public int MaxLogFiles { get; init; } = RollingFileLogger.DefaultMaxFiles;
    public int MaxStatsFiles { get; init; } = RollingStatsCsvLogger.DefaultMaxFiles;
    public Func<NetworkCheckResult>? NetworkCheckProvider { get; init; }
    public Func<string>? DriverStatusProvider { get; init; }
    public IClock? Clock { get; init; }
}

public sealed record DiagnosticsBundleResult(
    string ZipPath,
    IReadOnlyList<string> Entries);

public static class DiagnosticsBundleBuilder
{
    public const string PrivacyNotice =
        "Diagnostics include recent logs, stats CSVs, versions, network check, and driver status. No keys, pairing codes, or packet contents are ever included.";

    public static string GetDefaultDiagnosticsDirectory()
    {
        string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (string.IsNullOrWhiteSpace(localAppData))
            localAppData = AppContext.BaseDirectory;

        return Path.Combine(localAppData, "PhantomPad", "diagnostics");
    }

    public static DiagnosticsBundleResult CreateBundle(DiagnosticsBundleOptions? options = null)
    {
        options ??= new DiagnosticsBundleOptions();
        IClock clock = options.Clock ?? SystemClock.Instance;
        DateTimeOffset now = clock.UtcNow;

        string logsDir = string.IsNullOrWhiteSpace(options.LogsDirectory)
            ? RollingFileLogger.GetDefaultLogDirectory()
            : options.LogsDirectory;
        string statsDir = string.IsNullOrWhiteSpace(options.StatsDirectory)
            ? RollingStatsCsvLogger.GetDefaultLogDirectory()
            : options.StatsDirectory;
        string zipPath = string.IsNullOrWhiteSpace(options.OutputZipPath)
            ? Path.Combine(
                GetDefaultDiagnosticsDirectory(),
                string.Create(CultureInfo.InvariantCulture, $"phantompad-diagnostics-{now.UtcDateTime:yyyyMMdd-HHmmss}.zip"))
            : options.OutputZipPath;

        string? outDir = Path.GetDirectoryName(zipPath);
        if (!string.IsNullOrEmpty(outDir))
            Directory.CreateDirectory(outDir);

        string tempZip = zipPath + ".tmp";
        var entries = new List<string>();

        try
        {
            using (var fs = new FileStream(tempZip, FileMode.Create, FileAccess.Write, FileShare.None))
            using (var archive = new ZipArchive(fs, ZipArchiveMode.Create))
            {
                AddTextEntry(archive, "versions.txt", BuildVersionsText(now), entries);
                AddTextEntry(archive, "driver-status.txt", GetDriverStatusText(options.DriverStatusProvider), entries);
                AddTextEntry(archive, "network-check.txt", GetNetworkCheckText(options.NetworkCheckProvider), entries);

                if (options.Settings is not null)
                    AddTextEntry(archive, "settings-summary.txt", BuildSettingsSummaryText(options.Settings), entries);

                AddMatchingFiles(
                    archive,
                    logsDir,
                    "logs",
                    RollingFileLogger.IsRollingLogFileName,
                    Math.Max(1, options.MaxLogFiles),
                    entries);

                AddMatchingFiles(
                    archive,
                    statsDir,
                    "stats",
                    StatsCsvFormatter.IsRollingStatsFileName,
                    Math.Max(1, options.MaxStatsFiles),
                    entries);
            }

            File.Move(tempZip, zipPath, overwrite: true);
        }
        catch
        {
            try
            {
                if (File.Exists(tempZip))
                    File.Delete(tempZip);
            }
            catch
            {
            }

            throw;
        }

        return new DiagnosticsBundleResult(zipPath, entries);
    }

    public static string ProbeViGEmDriverStatus()
    {
        try
        {
            using var client = new ViGEmClient();
            return "ViGEmBus: Installed and accessible";
        }
        catch (VigemBusNotFoundException)
        {
            return "ViGEmBus: Not found (driver not installed)";
        }
        catch (Exception ex)
        {
            return $"ViGEmBus: Error ({ex.GetType().Name}: {ex.Message})";
        }
    }

    private static string BuildVersionsText(DateTimeOffset now)
    {
        var sb = new StringBuilder();
        sb.AppendLine($"GeneratedUtc: {now:yyyy-MM-ddTHH:mm:ss.fffZ}");
        sb.AppendLine($"EntryAssembly: {Assembly.GetEntryAssembly()?.GetName().Version?.ToString() ?? "unknown"}");
        sb.AppendLine($"WindowsAssembly: {typeof(DiagnosticsBundleBuilder).Assembly.GetName().Version?.ToString() ?? "unknown"}");
        sb.AppendLine($"CoreAssembly: {typeof(RollingStatsCsvLogger).Assembly.GetName().Version?.ToString() ?? "unknown"}");
        sb.AppendLine($"Framework: {RuntimeInformation.FrameworkDescription}");
        sb.AppendLine($"OS: {RuntimeInformation.OSDescription} ({RuntimeInformation.OSArchitecture})");
        sb.AppendLine($"ProcessArch: {RuntimeInformation.ProcessArchitecture}");
        return sb.ToString();
    }

    private static string GetDriverStatusText(Func<string>? provider)
    {
        try
        {
            return provider is not null ? provider() : ProbeViGEmDriverStatus();
        }
        catch (Exception ex)
        {
            return $"ViGEmBus: Probe failed ({ex.GetType().Name}: {ex.Message})";
        }
    }

    private static string GetNetworkCheckText(Func<NetworkCheckResult>? provider)
    {
        try
        {
            NetworkCheckResult result = provider is not null
                ? provider()
                : OperatingSystem.IsWindows()
                    ? NetworkInfo.RunNetworkCheck()
                    : throw new PlatformNotSupportedException("Network check requires Windows.");

            return NetworkInfo.FormatNetworkCheck(result);
        }
        catch (Exception ex)
        {
            return $"NetworkCheck unavailable: {ex.GetType().Name}: {ex.Message}";
        }
    }

    private static string BuildSettingsSummaryText(HostSettings settings)
    {
        var sb = new StringBuilder();
        sb.AppendLine($"Port: {settings.Port}");
        sb.AppendLine($"AllowPublic: {settings.AllowPublic}");
        sb.AppendLine($"StartWithWindows: {settings.StartWithWindows}");
        sb.AppendLine($"StartListening: {settings.StartListening}");
        sb.AppendLine($"SuspendGraceSec: {settings.SuspendGraceSec}");
        sb.AppendLine($"IdleGraceSec: {settings.IdleGraceSec}");
        sb.AppendLine($"LinkLostGraceSec: {settings.LinkLostGraceSec}");
        sb.AppendLine($"TapHoldMs: {settings.TapHoldMs}");
        return sb.ToString();
    }

    private static void AddTextEntry(ZipArchive archive, string entryName, string content, List<string> entries)
    {
        ZipArchiveEntry entry = archive.CreateEntry(entryName, CompressionLevel.Optimal);
        using Stream stream = entry.Open();
        using var writer = new StreamWriter(stream, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));
        writer.Write(content);
        entries.Add(entryName);
    }

    private static void AddMatchingFiles(
        ZipArchive archive,
        string directoryPath,
        string entryPrefix,
        Func<string, bool> isAllowedFileName,
        int maxFiles,
        List<string> entries)
    {
        if (!Directory.Exists(directoryPath))
            return;

        var candidates = new List<(string Name, string FullPath)>();
        foreach (string path in Directory.GetFiles(directoryPath))
        {
            string name = Path.GetFileName(path);
            if (isAllowedFileName(name))
                candidates.Add((name, path));
        }

        candidates.Sort(static (a, b) => StringComparer.OrdinalIgnoreCase.Compare(b.Name, a.Name));
        int count = Math.Min(maxFiles, candidates.Count);

        for (int i = 0; i < count; i++)
        {
            string entryName = $"{entryPrefix}/{candidates[i].Name}";
            try
            {
                using var source = new FileStream(candidates[i].FullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite);
                ZipArchiveEntry entry = archive.CreateEntry(entryName, CompressionLevel.Optimal);
                using Stream target = entry.Open();
                source.CopyTo(target);
                entries.Add(entryName);
            }
            catch (Exception)
            {
            }
        }
    }
}
