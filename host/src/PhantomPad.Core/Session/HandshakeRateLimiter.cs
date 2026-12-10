using System.Net;
using PhantomPad.Core.Time;

namespace PhantomPad.Core.Session;

public sealed class HandshakeRateLimiter
{
    public const int DefaultMaxTrackedSources = 256;
    private static readonly long OneSecondTicks = TimeSpan.FromSeconds(1).Ticks;

    private readonly IClock _clock;
    private readonly int _maxHandshakeGlobal;
    private readonly int _maxHandshakePerSource;
    private readonly int _maxDiscoveryGlobal;
    private readonly int _maxDiscoveryPerSource;
    private readonly int _maxVersionMismatchGlobal;
    private readonly int _maxTrackedSources;
    private readonly object _gate = new();

    private readonly Queue<long> _handshakeGlobal = new();
    private readonly Dictionary<EndPoint, Queue<long>> _handshakeBySource = new();

    private readonly Queue<long> _discoveryGlobal = new();
    private readonly Dictionary<EndPoint, Queue<long>> _discoveryBySource = new();

    private readonly Queue<long> _versionMismatchGlobal = new();
    private readonly Queue<EndPoint> _versionMismatchOrder = new();
    private readonly HashSet<EndPoint> _versionMismatchSeen = new();

    public HandshakeRateLimiter(
        IClock clock,
        int maxHandshakesPerSecondGlobal = 10,
        int maxHandshakesPerSecondPerSource = 3,
        int maxDiscoveryPerSecondGlobal = 10,
        int maxDiscoveryPerSecondPerSource = 1,
        int maxVersionMismatchPerSecondGlobal = 10,
        int maxTrackedSources = DefaultMaxTrackedSources)
    {
        ArgumentNullException.ThrowIfNull(clock);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxHandshakesPerSecondGlobal);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxHandshakesPerSecondPerSource);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxDiscoveryPerSecondGlobal);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxDiscoveryPerSecondPerSource);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxVersionMismatchPerSecondGlobal);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxTrackedSources);

        _clock = clock;
        _maxHandshakeGlobal = maxHandshakesPerSecondGlobal;
        _maxHandshakePerSource = maxHandshakesPerSecondPerSource;
        _maxDiscoveryGlobal = maxDiscoveryPerSecondGlobal;
        _maxDiscoveryPerSource = maxDiscoveryPerSecondPerSource;
        _maxVersionMismatchGlobal = maxVersionMismatchPerSecondGlobal;
        _maxTrackedSources = maxTrackedSources;
    }

    public bool AllowHandshake(EndPoint source)
    {
        ArgumentNullException.ThrowIfNull(source);
        lock (_gate)
        {
            return AllowWindowedLocked(source, _handshakeGlobal, _handshakeBySource, _maxHandshakeGlobal, _maxHandshakePerSource);
        }
    }

    public bool AllowDiscovery(EndPoint source)
    {
        ArgumentNullException.ThrowIfNull(source);
        lock (_gate)
        {
            return AllowWindowedLocked(source, _discoveryGlobal, _discoveryBySource, _maxDiscoveryGlobal, _maxDiscoveryPerSource);
        }
    }

    public bool TryClaimVersionMismatchReply(EndPoint source)
    {
        ArgumentNullException.ThrowIfNull(source);
        lock (_gate)
        {
            long nowTicks = _clock.UtcNow.UtcTicks;
            PruneOldEntries(_versionMismatchGlobal, nowTicks);
            if (_versionMismatchSeen.Contains(source) || _versionMismatchGlobal.Count >= _maxVersionMismatchGlobal)
                return false;

            if (_versionMismatchSeen.Count >= _maxTrackedSources && _versionMismatchOrder.TryDequeue(out EndPoint? oldest))
                _versionMismatchSeen.Remove(oldest);

            _versionMismatchSeen.Add(source);
            _versionMismatchOrder.Enqueue(source);
            _versionMismatchGlobal.Enqueue(nowTicks);
            return true;
        }
    }

    private bool AllowWindowedLocked(
        EndPoint source,
        Queue<long> globalQueue,
        Dictionary<EndPoint, Queue<long>> bySource,
        int maxGlobal,
        int maxPerSource)
    {
        long nowTicks = _clock.UtcNow.UtcTicks;
        PruneOldEntries(globalQueue, nowTicks);
        if (globalQueue.Count >= maxGlobal)
            return false;

        if (!bySource.TryGetValue(source, out Queue<long>? sourceQueue))
        {
            PruneEmptySourceBucketsLocked(bySource, nowTicks);
            if (bySource.Count >= _maxTrackedSources)
                EvictOldestSourceLocked(bySource);

            sourceQueue = new Queue<long>(maxPerSource);
            bySource[source] = sourceQueue;
        }
        else
        {
            PruneOldEntries(sourceQueue, nowTicks);
        }

        if (sourceQueue.Count >= maxPerSource)
            return false;

        globalQueue.Enqueue(nowTicks);
        sourceQueue.Enqueue(nowTicks);
        return true;
    }

    private static void PruneOldEntries(Queue<long> queue, long nowTicks)
    {
        while (queue.Count > 0 && nowTicks - queue.Peek() >= OneSecondTicks)
            queue.Dequeue();
    }

    private void PruneEmptySourceBucketsLocked(Dictionary<EndPoint, Queue<long>> bySource, long nowTicks)
    {
        if (bySource.Count < _maxTrackedSources)
            return;

        List<EndPoint>? toRemove = null;
        foreach (KeyValuePair<EndPoint, Queue<long>> kvp in bySource)
        {
            PruneOldEntries(kvp.Value, nowTicks);
            if (kvp.Value.Count == 0)
            {
                toRemove ??= [];
                toRemove.Add(kvp.Key);
            }
        }

        if (toRemove is not null)
        {
            for (int i = 0; i < toRemove.Count; i++)
                bySource.Remove(toRemove[i]);
        }
    }

    private static void EvictOldestSourceLocked(Dictionary<EndPoint, Queue<long>> bySource)
    {
        EndPoint? oldestKey = null;
        long oldestTick = long.MaxValue;
        foreach (KeyValuePair<EndPoint, Queue<long>> kvp in bySource)
        {
            long tick = kvp.Value.Count > 0 ? kvp.Value.Peek() : long.MinValue;
            if (oldestKey is null || tick < oldestTick)
            {
                oldestTick = tick;
                oldestKey = kvp.Key;
            }
        }

        if (oldestKey is not null)
            bySource.Remove(oldestKey);
    }
}
