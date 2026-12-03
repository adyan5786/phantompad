namespace PhantomPad.Core.Time;

public sealed class SystemClock : IClock
{
    public static readonly SystemClock Instance = new();

    public DateTimeOffset UtcNow => DateTimeOffset.UtcNow;

    public IDisposable Schedule(TimeSpan delay, Action callback)
    {
        ArgumentNullException.ThrowIfNull(callback);
        var dueTime = delay < TimeSpan.Zero ? TimeSpan.Zero : delay;
        return new Timer(static state => ((Action)state!)(), callback, dueTime, Timeout.InfiniteTimeSpan);
    }
}
