using PhantomPad.Core.Time;

namespace PhantomPad.Core.Stats;

public interface IHostLoadMonitor
{
    byte SampleLoadPct();
}

public static class HostLoadCalculator
{
    public const byte UnknownLoadPct = 255;

    public static byte ComputeLoadPct(long wallDeltaTicks, long cpuDeltaTicks, int processorCount)
    {
        if (wallDeltaTicks <= 0 || cpuDeltaTicks < 0 || processorCount <= 0)
            return UnknownLoadPct;

        double pct = (cpuDeltaTicks * 100.0) / (wallDeltaTicks * (double)processorCount);
        if (double.IsNaN(pct) || double.IsInfinity(pct))
            return UnknownLoadPct;

        int rounded = (int)Math.Round(Math.Clamp(pct, 0.0, 100.0));
        return (byte)rounded;
    }
}

public sealed class ProcessHostLoadMonitor : IHostLoadMonitor
{
    private readonly IClock _clock;
    private readonly Func<TimeSpan> _readTotalCpuTime;
    private readonly int _processorCount;
    private readonly long _minSampleIntervalTicks;

    private bool _hasBaseline;
    private long _lastWallTicks;
    private long _lastCpuTicks;
    private byte _cachedLoadPct = HostLoadCalculator.UnknownLoadPct;

    public ProcessHostLoadMonitor(
        IClock clock,
        TimeSpan? minSampleInterval = null,
        Func<TimeSpan>? readTotalCpuTime = null,
        int? processorCount = null)
    {
        ArgumentNullException.ThrowIfNull(clock);
        TimeSpan interval = minSampleInterval ?? TimeSpan.FromMilliseconds(500);
        if (interval < TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(minSampleInterval), interval, "Sample interval cannot be negative.");

        _clock = clock;
        _minSampleIntervalTicks = interval.Ticks;
        _readTotalCpuTime = readTotalCpuTime ?? ReadSystemCpuTime;
        _processorCount = Math.Max(1, processorCount ?? Environment.ProcessorCount);
    }

    private static TimeSpan ReadSystemCpuTime() => Environment.CpuUsage.TotalTime;

    public byte SampleLoadPct()
    {
        long nowWallTicks = _clock.UtcNow.UtcTicks;

        if (!_hasBaseline)
        {
            _lastWallTicks = nowWallTicks;
            _lastCpuTicks = _readTotalCpuTime().Ticks;
            _hasBaseline = true;
            return _cachedLoadPct;
        }

        long wallDelta = nowWallTicks - _lastWallTicks;
        if (wallDelta < _minSampleIntervalTicks || wallDelta <= 0)
            return _cachedLoadPct;

        long nowCpuTicks = _readTotalCpuTime().Ticks;
        long cpuDelta = nowCpuTicks - _lastCpuTicks;

        _lastWallTicks = nowWallTicks;
        _lastCpuTicks = nowCpuTicks;
        _cachedLoadPct = HostLoadCalculator.ComputeLoadPct(wallDelta, cpuDelta, _processorCount);
        return _cachedLoadPct;
    }
}
