using System.Globalization;
using System.Text;
using PhantomPad.Core.Time;

namespace PhantomPad.Windows.Logging;

public sealed class RollingFileLogger : IDisposable
{
    public const int DefaultMaxFiles = 7;
    public const long MaxFileBytes = 5 * 1024 * 1024;
    public const string FilePrefix = "phantompad-";
    public const string FileExtension = ".log";

    private readonly string _directoryPath;
    private readonly IClock _clock;
    private readonly int _maxFiles;
    private readonly Lock _gate = new();

    private StreamWriter? _writer;
    private string? _currentFileName;
    private long _currentFileBytes;
    private bool _disposed;

    public RollingFileLogger(
        string? directoryPath = null,
        IClock? clock = null,
        int maxFiles = DefaultMaxFiles)
    {
        if (maxFiles < 1)
            throw new ArgumentOutOfRangeException(nameof(maxFiles), maxFiles, "maxFiles must be at least 1.");

        _directoryPath = string.IsNullOrWhiteSpace(directoryPath)
            ? GetDefaultLogDirectory()
            : directoryPath;
        _clock = clock ?? SystemClock.Instance;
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

    public static string GetFileName(DateTimeOffset timestampUtc) =>
        string.Create(CultureInfo.InvariantCulture, $"{FilePrefix}{timestampUtc.UtcDateTime:yyyyMMdd}{FileExtension}");

    public static bool IsRollingLogFileName(string fileName)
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

    public static IReadOnlyList<string> SelectExpiredFiles(IReadOnlyList<string> filePaths, int maxFiles)
    {
        if (maxFiles < 1)
            throw new ArgumentOutOfRangeException(nameof(maxFiles), maxFiles, "maxFiles must be at least 1.");

        var matching = new List<(string Name, string FullPath)>();
        foreach (string path in filePaths)
        {
            string name = Path.GetFileName(path);
            if (IsRollingLogFileName(name))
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

    public void Info(string category, string message) => Write("INFO", category, message);
    public void Warn(string category, string message) => Write("WARN", category, message);
    public void Error(string category, string message) => Write("ERROR", category, message);

    public void WriteStartMarker(string version, int processId) =>
        WriteRawLine(_clock.UtcNow, $"--- PhantomPad start v{SanitizeVersion(version)} pid={processId} ---");

    public void WriteStopMarker(string version, int processId) =>
        WriteRawLine(_clock.UtcNow, $"--- PhantomPad stop v{SanitizeVersion(version)} pid={processId} ---");

    public void Write(string level, string category, string message)
    {
        if (string.IsNullOrWhiteSpace(message))
            return;

        string safeLevel = string.IsNullOrWhiteSpace(level) ? "INFO" : level.Trim();
        string safeCategory = string.IsNullOrWhiteSpace(category) ? "Host" : category.Trim();
        string sanitized = message.Replace('\r', ' ').Replace('\n', ' ').Trim();
        if (sanitized.Length > 1024)
            sanitized = sanitized[..1024];

        DateTimeOffset now = _clock.UtcNow;
        string line = string.Create(
            CultureInfo.InvariantCulture,
            $"{now:yyyy-MM-ddTHH:mm:ss.fffZ} [{safeLevel}] [{safeCategory}] {sanitized}");

        WriteRawLine(now, line);
    }

    private static string SanitizeVersion(string? version)
    {
        if (string.IsNullOrWhiteSpace(version))
            return "unknown";

        string sanitized = version.Replace('\r', ' ').Replace('\n', ' ').Trim();
        return sanitized.Length > 64 ? sanitized[..64] : sanitized;
    }

    private void WriteRawLine(DateTimeOffset now, string line)
    {
        lock (_gate)
        {
            if (_disposed)
                return;

            try
            {
                EnsureWriter(now);
                if (_writer is null || _currentFileBytes >= MaxFileBytes)
                    return;

                _writer.WriteLine(line);
                _writer.Flush();
                _currentFileBytes += Encoding.UTF8.GetByteCount(line) + Environment.NewLine.Length;
            }
            catch (Exception)
            {
            }
        }
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            CloseWriter();
        }
    }

    private void EnsureWriter(DateTimeOffset now)
    {
        string targetName = GetFileName(now);
        if (_writer is not null && string.Equals(_currentFileName, targetName, StringComparison.OrdinalIgnoreCase))
            return;

        CloseWriter();
        Directory.CreateDirectory(_directoryPath);

        string fullPath = Path.Combine(_directoryPath, targetName);
        var stream = new FileStream(fullPath, FileMode.Append, FileAccess.Write, FileShare.ReadWrite);
        _writer = new StreamWriter(stream, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));
        _currentFileName = targetName;
        _currentFileBytes = stream.Length;

        PruneExpiredFiles();
    }

    private void PruneExpiredFiles()
    {
        try
        {
            string[] existing = Directory.GetFiles(_directoryPath, $"{FilePrefix}*{FileExtension}");
            IReadOnlyList<string> expired = SelectExpiredFiles(existing, _maxFiles);
            for (int i = 0; i < expired.Count; i++)
            {
                try
                {
                    File.Delete(expired[i]);
                }
                catch (Exception)
                {
                }
            }
        }
        catch (Exception)
        {
        }
    }

    private void CloseWriter()
    {
        _writer?.Dispose();
        _writer = null;
        _currentFileName = null;
        _currentFileBytes = 0;
    }
}
