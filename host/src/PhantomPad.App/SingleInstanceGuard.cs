namespace PhantomPad.App;

internal sealed class SingleInstanceGuard : IDisposable
{
    public const string DefaultMutexName = @"Local\PhantomPad.App.SingleInstance";
    public const string DefaultFocusEventName = @"Local\PhantomPad.App.FocusEvent";

    private readonly Mutex _mutex;
    private readonly EventWaitHandle? _focusEvent;
    private readonly RegisteredWaitHandle? _waitRegistration;
    private bool _disposed;

    public SingleInstanceGuard(
        string mutexName = DefaultMutexName,
        string focusEventName = DefaultFocusEventName)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(mutexName);
        ArgumentException.ThrowIfNullOrWhiteSpace(focusEventName);

        _mutex = new Mutex(initiallyOwned: true, mutexName, out bool createdNew);
        IsPrimaryInstance = createdNew;

        if (!createdNew)
        {
            TrySignalFocus(focusEventName);
            _mutex.Dispose();
            return;
        }

        _focusEvent = new EventWaitHandle(initialState: false, EventResetMode.AutoReset, focusEventName);
        _waitRegistration = ThreadPool.RegisterWaitForSingleObject(
            _focusEvent,
            static (state, timedOut) =>
            {
                if (!timedOut && state is SingleInstanceGuard guard)
                    guard.FocusRequested?.Invoke();
            },
            this,
            Timeout.Infinite,
            executeOnlyOnce: false);
    }

    public bool IsPrimaryInstance { get; }

    public event Action? FocusRequested;

    public void Dispose()
    {
        if (_disposed)
            return;
        _disposed = true;

        _waitRegistration?.Unregister(null);
        _focusEvent?.Dispose();

        if (IsPrimaryInstance)
        {
            try { _mutex.ReleaseMutex(); } catch (ApplicationException) { }
            _mutex.Dispose();
        }
    }

    private static void TrySignalFocus(string focusEventName)
    {
        try
        {
            using EventWaitHandle existing = EventWaitHandle.OpenExisting(focusEventName);
            existing.Set();
        }
        catch (WaitHandleCannotBeOpenedException)
        {
        }
        catch (UnauthorizedAccessException)
        {
        }
    }
}
