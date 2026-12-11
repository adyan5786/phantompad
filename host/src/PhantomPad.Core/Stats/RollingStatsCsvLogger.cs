using System.Globalization;
using PhantomPad.Core.Time;

namespace PhantomPad.Core.Stats;

public sealed class IntervalGapTracker
{
    private const long NoEventTicks = long.MinValue;

    private long _count;
    private long _maxGapTicks;
    private long _lastEventTicks = NoEventTicks;

    public void Record(long nowTicks)
    {
        Interlocked.Increment(ref _count);
        long prevTicks = Interlocked.Exchange(ref _lastEventTicks, nowTicks);
        if (prevTicks == NoEventTicks)
            return;

        long gapTicks = nowTicks - prevTicks;
        if (gapTicks <= 0)
            return;

        while (true)
        {
            long currentMax = Interlocked.Read(ref _maxGapTicks);
            if (gapTicks <= currentMax)
                break;
            if (Interlocked.CompareExchange(ref _maxGapTicks, gapTicks, currentMax) == currentMax)
                break;
        }
    }

    public long TakeCountAndReset() => Interlocked.Exchange(ref _count, 0);

    public double TakeMaxGapMsAndReset() =>
        (double)Interlocked.Exchange(ref _maxGapTicks, 0) / TimeSpan.TicksPerMillisecond;

    public void Reset()
    {
        Interlocked.Exchange(ref _count, 0);
        Interlocked.Exchange(ref _maxGapTicks, 0);
        Interlocked.Exchange(ref _lastEventTicks, NoEventTicks);
    }
}

public readonly record struct HostStatsSample(
    DateTimeOffset TimestampUtc,
    long FramesPerSec,
    long StaleDrops,
    double LongestGapMs,
    uint RxReceived,
    uint RxLost,
    uint RxOutOfOrder,
    double LossPct,
    byte HostLoadPct,
    long AcksSent = 0,
    double AckSendGapMaxMs = 0.0);

public static class StatsCsvFormatter
{
    public const string HeaderLine =
        "timestamp_utc,frames_per_sec,stale_drops,longest_gap_ms,rx_received,rx_lost,rx_out_of_order,loss_pct,host_load_pct,acks_sent,ack_send_gap_max_ms";

    public const string FilePrefix = "stats-";
    public const string FileExtension = ".csv";

    public static string GetFileName(DateTimeOffset timestampUtc) =>
        string.Create(CultureInfo.InvariantCulture, $"{FilePrefix}{timestampUtc.UtcDateTime:yyyyMMdd}{FileExtension}");

    public static string FormatRow(in HostStatsSample sample) =>
        string.Create(
            CultureInfo.InvariantCulture,
            $"{sample.TimestampUtc:yyyy-MM-ddTHH:mm:ss.fffZ},{sample.FramesPerSec},{sample.StaleDrops},{sample.LongestGapMs:F2},{sample.RxReceived},{sample.RxLost},{sample.RxOutOfOrder},{sample.LossPct:F2},{sample.HostLoadPct},{sample.AcksSent},{sample.AckSendGapMaxMs:F2}");

    public static IReadOnlyList<string> SelectExpiredFiles(IReadOnlyList<string> filePaths, int maxFiles)
    {
        if (maxFiles < 1)
            throw new ArgumentOutOfRangeException(nameof(maxFiles), maxFiles, "maxFiles must be at least 1.");

        var matching = new List<(string Name, string FullPath)>();
        foreach (string path in filePaths)
        {
            string name = Path.GetFileName(path);
            if (IsRollingStatsFileName(name))
                matching.Add((name, path));
        }

        if (matching.Count <= maxFiles)
            return Array.Empty<string>();

        matching.Sort(static (a, b) => StringComparer.OrdinalIgnoreCase.Compare(b.Name, a.Name));
        var expired = new List<string>(matching.Count - maxFiles);
        for (int i = maxFiles; i < matching.Count; i++)
            expired.Add(matching[i].FullPath);

        return expired;
    }

    public static bool IsRollingStatsFileName(string fileName)
    {
        if (fileName.Length != FilePrefix.Length + 8 + FileExtension.Length)
            return false;

        if (!fileName.StartsWith(FilePrefix, StringComparison.OrdinalIgnoreCase) ||
            !fileName.EndsWith(FileExtension, StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }

        ReadOnlySpan<char> datePart = fileName.AsSpan(FilePrefix.Length, 8);
        for (int i = 0; i < datePart.Length; i++)
        {
            if (datePart[i] is < '0' or > '9')
                return false;
        }

        return true;
    }
}

public sealed class RollingStatsCsvLogger : IDisposable
{
    public const int DefaultMaxFiles = 7;

    private readonly string _directoryPath;
    private readonly IClock _clock;
    private readonly int _maxFiles;
    private readonly object _gate = new();

    private string? _activeFileName;
    private StreamWriter? _writer;
    private bool _disposed;

    public RollingStatsCsvLogger(string directoryPath, IClock clock, int maxFiles = DefaultMaxFiles)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(directoryPath);
        ArgumentNullException.ThrowIfNull(clock);
        if (maxFiles < 1)
            throw new ArgumentOutOfRangeException(nameof(maxFiles), maxFiles, "maxFiles must be at least 1.");

        _directoryPath = directoryPath;
        _clock = clock;
        _maxFiles = maxFiles;
    }

    public string DirectoryPath => _directoryPath;

    public static string GetDefaultLogDirectory()
    {
        string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (string.IsNullOrWhiteSpace(localAppData))
            localAppData = AppContext.BaseDirectory;

        return Path.Combine(localAppData, "PhantomPad", "logs");
    }

    public void WriteSample(in HostStatsSample sample)
    {
        DateTimeOffset timestamp = sample.TimestampUtc == default ? _clock.UtcNow : sample.TimestampUtc;
        HostStatsSample stamped = sample with { TimestampUtc = timestamp };
        string targetFileName = StatsCsvFormatter.GetFileName(timestamp);
        string row = StatsCsvFormatter.FormatRow(in stamped);

        lock (_gate)
        {
            if (_disposed)
                return;

            EnsureWriterLocked(targetFileName);
            _writer!.WriteLine(row);
        }
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _writer?.Dispose();
            _writer = null;
            _activeFileName = null;
        }
    }

    private void EnsureWriterLocked(string targetFileName)
    {
        if (_writer is not null && string.Equals(_activeFileName, targetFileName, StringComparison.OrdinalIgnoreCase))
            return;

        _writer?.Dispose();
        _writer = null;

        Directory.CreateDirectory(_directoryPath);
        string fullPath = Path.Combine(_directoryPath, targetFileName);
        bool needsHeader = !File.Exists(fullPath) || new FileInfo(fullPath).Length == 0;

        var stream = new FileStream(fullPath, FileMode.Append, FileAccess.Write, FileShare.Read);
        _writer = new StreamWriter(stream) { AutoFlush = true };
        _activeFileName = targetFileName;

        if (needsHeader)
            _writer.WriteLine(StatsCsvFormatter.HeaderLine);

        PruneExpiredFilesLocked();
    }

    private void PruneExpiredFilesLocked()
    {
        string[] existing = Directory.GetFiles(_directoryPath, "stats-*.csv");
        IReadOnlyList<string> expired = StatsCsvFormatter.SelectExpiredFiles(existing, _maxFiles);
        for (int i = 0; i < expired.Count; i++)
        {
            try
            {
                File.Delete(expired[i]);
            }
            catch (IOException)
            {
            }
            catch (UnauthorizedAccessException)
            {
            }
        }
    }
}
