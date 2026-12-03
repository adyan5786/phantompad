namespace PhantomPad.Core.Time;

public interface IClock
{
    DateTimeOffset UtcNow { get; }

    IDisposable Schedule(TimeSpan delay, Action callback);
}
