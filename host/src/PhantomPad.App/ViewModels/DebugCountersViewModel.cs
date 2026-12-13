using System.Diagnostics;
using PhantomPad.Core.Time;

namespace PhantomPad.App.ViewModels;

internal readonly record struct DebugCountersSnapshot(
    double WorkingSetMb,
    double CpuPct,
    double AllocationsPerSecKb,
    int Gen0Collections,
    int Gen1Collections,
    int Gen2Collections);

internal sealed class DebugCountersViewModel
{
    private readonly IClock _clock;
    private readonly Func<long> _readWorkingSetBytes;
    private readonly Func<TimeSpan> _readTotalCpuTime;
    private readonly Func<long> _readAllocatedBytes;
    private readonly Func<(int Gen0, int Gen1, int Gen2)> _readGcCounts;
    private readonly int _processorCount;

    private bool _hasBaseline;
    private long _lastWallTicks;
    private long _lastCpuTicks;
    private long _lastAllocBytes;

    public DebugCountersViewModel(
        IClock? clock = null,
        Func<long>? readWorkingSetBytes = null,
        Func<TimeSpan>? readTotalCpuTime = null,
        Func<long>? readAllocatedBytes = null,
        Func<(int Gen0, int Gen1, int Gen2)>? readGcCounts = null,
        int? processorCount = null)
    {
        _clock = clock ?? SystemClock.Instance;
        _readWorkingSetBytes = readWorkingSetBytes ?? DefaultReadWorkingSetBytes;
        _readTotalCpuTime = readTotalCpuTime ?? DefaultReadTotalCpuTime;
        _readAllocatedBytes = readAllocatedBytes ?? DefaultReadAllocatedBytes;
        _readGcCounts = readGcCounts ?? DefaultReadGcCounts;
        _processorCount = Math.Max(1, processorCount ?? Environment.ProcessorCount);
    }

    public event Action? Changed;

    public DebugCountersSnapshot Current { get; private set; }

    public string WorkingSetText => $"{Current.WorkingSetMb:F1} MB";
    public string CpuText => $"{Current.CpuPct:F2} %";
    public string AllocationsPerSecText => $"{Current.AllocationsPerSecKb:F1} KB/s";
    public string GcCollectionsText =>
        $"G0: {Current.Gen0Collections} | G1: {Current.Gen1Collections} | G2: {Current.Gen2Collections}";

    public DebugCountersSnapshot Sample()
    {
        long nowWallTicks = _clock.UtcNow.UtcTicks;
        long workingSetBytes = _readWorkingSetBytes();
        long nowCpuTicks = _readTotalCpuTime().Ticks;
        long nowAllocBytes = _readAllocatedBytes();
        (int gen0, int gen1, int gen2) = _readGcCounts();

        double cpuPct = 0.0;
        double allocsPerSecKb = 0.0;

        if (_hasBaseline)
        {
            long wallDeltaTicks = nowWallTicks - _lastWallTicks;
            if (wallDeltaTicks > 0)
            {
                double wallSec = (double)wallDeltaTicks / TimeSpan.TicksPerSecond;
                long cpuDeltaTicks = nowCpuTicks - _lastCpuTicks;
                if (cpuDeltaTicks >= 0)
                {
                    double rawCpu = (cpuDeltaTicks * 100.0) / (wallDeltaTicks * (double)_processorCount);
                    if (!double.IsNaN(rawCpu) && !double.IsInfinity(rawCpu))
                        cpuPct = Math.Clamp(rawCpu, 0.0, 100.0);
                }

                long allocDelta = nowAllocBytes - _lastAllocBytes;
                if (allocDelta >= 0)
                    allocsPerSecKb = (allocDelta / 1024.0) / wallSec;
            }
        }

        _lastWallTicks = nowWallTicks;
        _lastCpuTicks = nowCpuTicks;
        _lastAllocBytes = nowAllocBytes;
        _hasBaseline = true;

        var snapshot = new DebugCountersSnapshot(
            WorkingSetMb: workingSetBytes / (1024.0 * 1024.0),
            CpuPct: cpuPct,
            AllocationsPerSecKb: allocsPerSecKb,
            Gen0Collections: gen0,
            Gen1Collections: gen1,
            Gen2Collections: gen2);

        Current = snapshot;
        Changed?.Invoke();
        return snapshot;
    }

    private static long DefaultReadWorkingSetBytes()
    {
        using var proc = Process.GetCurrentProcess();
        return proc.WorkingSet64;
    }

    private static TimeSpan DefaultReadTotalCpuTime() => Environment.CpuUsage.TotalTime;
    private static long DefaultReadAllocatedBytes() => GC.GetTotalAllocatedBytes(precise: false);
    private static (int Gen0, int Gen1, int Gen2) DefaultReadGcCounts() =>
        (GC.CollectionCount(0), GC.CollectionCount(1), GC.CollectionCount(2));
}
