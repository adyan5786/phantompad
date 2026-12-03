using PhantomPad.Core.Time;

namespace PhantomPad.Core.Pad;

public sealed class PadLifecycle : IDisposable
{
    private readonly IVirtualPad _pad;
    private readonly IClock _clock;
    private readonly PadLifecycleOptions _options;
    private readonly object _gate = new();

    private IDisposable? _unplugTimer;
    private long _unplugGeneration;
    private string? _activeDeviceId;
    private volatile bool _sessionActive;
    private volatile bool _disposed;

    public PadLifecycle(IVirtualPad pad, IClock clock, PadLifecycleOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(pad);
        ArgumentNullException.ThrowIfNull(clock);

        _pad = pad;
        _clock = clock;
        _options = options ?? new PadLifecycleOptions();
    }

    public bool IsPlugged => _pad.IsPlugged;

    public string? ActiveDeviceId
    {
        get
        {
            lock (_gate)
                return _activeDeviceId;
        }
    }

    public bool HasPendingUnplug
    {
        get
        {
            lock (_gate)
                return _unplugTimer is not null;
        }
    }

    public event Action? Plugged;

    public event Action? Unplugged;

    public event Action? Neutralized;

    public PadResult OnSessionStarted(string deviceId)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        ArgumentException.ThrowIfNullOrWhiteSpace(deviceId);

        var pluggedNow = false;
        lock (_gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            CancelPendingUnplugLocked();

            if (!_pad.IsPlugged)
            {
                var plugResult = _pad.Plug();
                if (!plugResult.IsSuccess)
                    return plugResult;

                pluggedNow = true;
            }

            _activeDeviceId = deviceId;
            _sessionActive = true;
        }

        if (pluggedNow)
            Plugged?.Invoke();

        return PadResult.Ok();
    }

    public PadResult OnInput(in PadState state)
    {
        if (_disposed || !_sessionActive)
            return PadResult.Fail(PadError.NotPlugged);

        return _pad.Submit(in state);
    }

    public PadResult OnNeutralize()
    {
        if (_disposed || !_pad.IsPlugged)
            return PadResult.Fail(PadError.NotPlugged);

        var result = _pad.Submit(in PadState.Neutral);
        if (result.IsSuccess)
            Neutralized?.Invoke();

        return result;
    }

    public void OnSessionEnded(SessionEndReason reason)
    {
        var grace = _options.GetGrace(reason);

        lock (_gate)
        {
            if (_disposed || !_sessionActive)
                return;

            _sessionActive = false;
            _activeDeviceId = null;
            CancelPendingUnplugLocked();
        }

        if (_pad.IsPlugged && _pad.Submit(in PadState.Neutral).IsSuccess)
            Neutralized?.Invoke();

        if (grace <= TimeSpan.Zero)
        {
            UnplugNow();
            return;
        }

        IDisposable? timer = null;
        long generation;
        lock (_gate)
        {
            if (_disposed || _sessionActive || !_pad.IsPlugged)
                return;

            generation = _unplugGeneration;
            timer = _clock.Schedule(grace, () => OnGraceElapsed(generation));
            if (_disposed || _sessionActive || !_pad.IsPlugged || generation != _unplugGeneration)
            {
                timer.Dispose();
                return;
            }

            _unplugTimer = timer;
        }
    }

    public void Dispose()
    {
        bool wasPlugged;
        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _sessionActive = false;
            _activeDeviceId = null;
            CancelPendingUnplugLocked();
            wasPlugged = _pad.IsPlugged;
        }

        if (wasPlugged)
        {
            if (_pad.Submit(in PadState.Neutral).IsSuccess)
                Neutralized?.Invoke();

            _pad.Unplug();
            Unplugged?.Invoke();
        }
    }

    private void UnplugNow()
    {
        var unpluggedNow = false;
        lock (_gate)
        {
            if (_disposed || _sessionActive || !_pad.IsPlugged)
                return;

            _pad.Unplug();
            unpluggedNow = true;
        }

        if (unpluggedNow)
            Unplugged?.Invoke();
    }

    private void OnGraceElapsed(long generation)
    {
        var unpluggedNow = false;
        lock (_gate)
        {
            if (_disposed || _sessionActive || generation != _unplugGeneration)
                return;

            _unplugTimer?.Dispose();
            _unplugTimer = null;

            if (_pad.IsPlugged)
            {
                _pad.Unplug();
                unpluggedNow = true;
            }
        }

        if (unpluggedNow)
            Unplugged?.Invoke();
    }

    private void CancelPendingUnplugLocked()
    {
        _unplugGeneration++;
        _unplugTimer?.Dispose();
        _unplugTimer = null;
    }
}
