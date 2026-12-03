using PhantomPad.Core.Time;

namespace PhantomPad.Core.Tests.Time;

public sealed class FakeClock : IClock
{
    private readonly List<ScheduledItem> _scheduled = new();
    private long _nextSequence;

    public FakeClock(DateTimeOffset? initialTime = null)
    {
        UtcNow = initialTime ?? new DateTimeOffset(2026, 1, 1, 0, 0, 0, TimeSpan.Zero);
    }

    public DateTimeOffset UtcNow { get; private set; }

    public int PendingCount => _scheduled.Count(static item => !item.Cancelled);

    public IDisposable Schedule(TimeSpan delay, Action callback)
    {
        ArgumentNullException.ThrowIfNull(callback);

        var clampedDelay = delay < TimeSpan.Zero ? TimeSpan.Zero : delay;
        var item = new ScheduledItem(UtcNow + clampedDelay, _nextSequence++, callback);
        _scheduled.Add(item);
        return new Handle(item);
    }

    public void Advance(TimeSpan delta)
    {
        if (delta < TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(delta), delta, "Cannot advance backwards.");

        var target = UtcNow + delta;
        while (true)
        {
            ScheduledItem? next = null;
            for (var i = 0; i < _scheduled.Count; i++)
            {
                var candidate = _scheduled[i];
                if (candidate.Cancelled || candidate.DueTime > target)
                    continue;

                if (next is null ||
                    candidate.DueTime < next.DueTime ||
                    (candidate.DueTime == next.DueTime && candidate.Sequence < next.Sequence))
                {
                    next = candidate;
                }
            }

            if (next is null)
                break;

            _scheduled.Remove(next);
            UtcNow = next.DueTime;
            next.Callback();
        }

        UtcNow = target;
    }

    private sealed class ScheduledItem(DateTimeOffset dueTime, long sequence, Action callback)
    {
        public DateTimeOffset DueTime { get; } = dueTime;
        public long Sequence { get; } = sequence;
        public Action Callback { get; } = callback;
        public bool Cancelled { get; set; }
    }

    private sealed class Handle(ScheduledItem item) : IDisposable
    {
        public void Dispose() => item.Cancelled = true;
    }
}
