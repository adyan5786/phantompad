using PhantomPad.Core.Time;

namespace PhantomPad.Core.Session;

public enum PairingWindowCloseReason
{
    Expired = 0,
    MaxAttemptsReached = 1,
    Completed = 2,
    UserClosed = 3,
}

public sealed class PairingWindow : IDisposable
{
    public static readonly TimeSpan DefaultDuration = TimeSpan.FromSeconds(120);
    public const int DefaultMaxAttempts = 3;

    private readonly IClock _clock;
    private readonly TimeSpan _duration;
    private readonly int _maxFailedAttempts;
    private readonly object _gate = new();

    private IDisposable? _expiryTimer;
    private long _openGeneration;
    private bool _isOpen;
    private int _failedAttempts;
    private bool _hasActiveRequest;
    private bool _isAwaitingDecision;
    private bool _isConfirmedByHost;
    private string? _activeDeviceName;
    private string? _activeCode6;
    private DateTimeOffset? _expiresAtUtc;
    private bool _disposed;

    public PairingWindow(
        IClock clock,
        TimeSpan? duration = null,
        int maxFailedAttempts = DefaultMaxAttempts)
    {
        ArgumentNullException.ThrowIfNull(clock);
        TimeSpan effectiveDuration = duration ?? DefaultDuration;
        if (effectiveDuration <= TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(duration), effectiveDuration, "Duration must be positive.");
        if (maxFailedAttempts <= 0)
            throw new ArgumentOutOfRangeException(nameof(maxFailedAttempts), maxFailedAttempts, "Max failed attempts must be positive.");

        _clock = clock;
        _duration = effectiveDuration;
        _maxFailedAttempts = maxFailedAttempts;
    }

    public event Action<string, string>? RequestReceived;

    internal event Action? RequestConfirmed;

    internal event Action? RequestDeclined;

    internal event Action? RequestTimedOut;

    internal event Action? RequestAborted;

    public event Action<PairingWindowCloseReason>? Closed;

    public bool IsOpen
    {
        get { lock (_gate) return _isOpen && !_disposed; }
    }

    public int FailedAttempts
    {
        get { lock (_gate) return _failedAttempts; }
    }

    public int MaxFailedAttempts => _maxFailedAttempts;

    public TimeSpan Duration => _duration;

    public bool HasActiveRequest
    {
        get { lock (_gate) return _hasActiveRequest; }
    }

    public string? ActiveDeviceName
    {
        get { lock (_gate) return _activeDeviceName; }
    }

    public string? ActiveCode6
    {
        get { lock (_gate) return _activeCode6; }
    }

    public DateTimeOffset? ExpiresAtUtc
    {
        get { lock (_gate) return _expiresAtUtc; }
    }

    public TimeSpan RemainingTime
    {
        get
        {
            lock (_gate)
            {
                if (!_isOpen || _expiresAtUtc is null)
                    return TimeSpan.Zero;

                TimeSpan remaining = _expiresAtUtc.Value - _clock.UtcNow;
                return remaining > TimeSpan.Zero ? remaining : TimeSpan.Zero;
            }
        }
    }

    public void Open()
    {
        IDisposable? oldTimer;
        bool hadActive;
        long gen;

        lock (_gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);

            oldTimer = _expiryTimer;
            _expiryTimer = null;
            hadActive = _hasActiveRequest;
            ClearActiveRequestLocked();

            gen = ++_openGeneration;
            _isOpen = true;
            _failedAttempts = 0;
            _expiresAtUtc = _clock.UtcNow + _duration;
            _expiryTimer = _clock.Schedule(_duration, () => OnExpiryTimer(gen));
        }

        oldTimer?.Dispose();
        if (hadActive)
            RequestAborted?.Invoke();
    }

    public void Close()
    {
        CloseInternal(PairingWindowCloseReason.UserClosed);
    }

    public bool ConfirmActiveRequest()
    {
        lock (_gate)
        {
            if (_disposed || !_isOpen || !_hasActiveRequest || !_isAwaitingDecision || _isConfirmedByHost)
                return false;

            _isConfirmedByHost = true;
        }

        RequestConfirmed?.Invoke();
        return true;
    }

    public bool DeclineActiveRequest()
    {
        bool closedByAttempts = false;
        IDisposable? timerToDispose = null;

        lock (_gate)
        {
            if (_disposed || !_isOpen || !_hasActiveRequest)
                return false;

            ClearActiveRequestLocked();
            _failedAttempts++;
            if (_failedAttempts >= _maxFailedAttempts)
            {
                timerToDispose = CloseLocked();
                closedByAttempts = true;
            }
        }

        timerToDispose?.Dispose();
        RequestDeclined?.Invoke();
        if (closedByAttempts)
            Closed?.Invoke(PairingWindowCloseReason.MaxAttemptsReached);

        return true;
    }

    internal bool TryBeginRequest()
    {
        lock (_gate)
        {
            if (_disposed || !_isOpen || _hasActiveRequest)
                return false;

            _hasActiveRequest = true;
            _isAwaitingDecision = false;
            _isConfirmedByHost = false;
            _activeDeviceName = null;
            _activeCode6 = null;
            return true;
        }
    }

    internal bool PresentRequest(string deviceName, string code6)
    {
        lock (_gate)
        {
            if (_disposed || !_isOpen || !_hasActiveRequest)
                return false;

            _activeDeviceName = deviceName;
            _activeCode6 = code6;
            _isAwaitingDecision = true;
        }

        RequestReceived?.Invoke(deviceName, code6);
        return true;
    }

    internal bool FailActiveRequest()
    {
        bool closedByAttempts = false;
        IDisposable? timerToDispose = null;

        lock (_gate)
        {
            if (!_hasActiveRequest)
                return false;

            ClearActiveRequestLocked();
            _failedAttempts++;
            if (_isOpen && _failedAttempts >= _maxFailedAttempts)
            {
                timerToDispose = CloseLocked();
                closedByAttempts = true;
            }
        }

        timerToDispose?.Dispose();
        if (closedByAttempts)
            Closed?.Invoke(PairingWindowCloseReason.MaxAttemptsReached);

        return true;
    }

    internal bool CompleteActiveRequest()
    {
        IDisposable? timerToDispose;
        lock (_gate)
        {
            if (!_hasActiveRequest)
                return false;

            ClearActiveRequestLocked();
            timerToDispose = CloseLocked();
        }

        timerToDispose?.Dispose();
        Closed?.Invoke(PairingWindowCloseReason.Completed);
        return true;
    }

    public void Dispose()
    {
        IDisposable? timerToDispose;
        bool hadActive;

        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            hadActive = _hasActiveRequest;
            ClearActiveRequestLocked();
            timerToDispose = CloseLocked();
        }

        timerToDispose?.Dispose();
        if (hadActive)
            RequestAborted?.Invoke();
    }

    private void OnExpiryTimer(long generation)
    {
        bool hadActive;
        IDisposable? timerToDispose;

        lock (_gate)
        {
            if (_disposed || !_isOpen || generation != _openGeneration)
                return;

            hadActive = _hasActiveRequest;
            ClearActiveRequestLocked();
            timerToDispose = CloseLocked();
        }

        timerToDispose?.Dispose();
        if (hadActive)
            RequestTimedOut?.Invoke();

        Closed?.Invoke(PairingWindowCloseReason.Expired);
    }

    private void CloseInternal(PairingWindowCloseReason reason)
    {
        IDisposable? timerToDispose;
        bool wasOpen;
        bool hadActive;

        lock (_gate)
        {
            if (_disposed || !_isOpen)
                return;

            wasOpen = _isOpen;
            hadActive = _hasActiveRequest;
            ClearActiveRequestLocked();
            timerToDispose = CloseLocked();
        }

        timerToDispose?.Dispose();
        if (hadActive)
            RequestAborted?.Invoke();
        if (wasOpen)
            Closed?.Invoke(reason);
    }

    private IDisposable? CloseLocked()
    {
        _openGeneration++;
        _isOpen = false;
        _expiresAtUtc = null;
        IDisposable? timer = _expiryTimer;
        _expiryTimer = null;
        return timer;
    }

    private void ClearActiveRequestLocked()
    {
        _hasActiveRequest = false;
        _isAwaitingDecision = false;
        _isConfirmedByHost = false;
        _activeDeviceName = null;
        _activeCode6 = null;
    }
}
