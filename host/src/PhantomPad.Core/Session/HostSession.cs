using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Time;

namespace PhantomPad.Core.Session;

public sealed class HostSession : IDisposable
{
    private static readonly TimeSpan DefaultLinkLostGrace = TimeSpan.FromSeconds(20);

    private readonly PadLifecycle? _padLifecycle;
    private readonly IClock? _clock;
    private readonly TimeSpan _linkLostGrace;
    private readonly object _gate = new();

    private SessionState _state = SessionState.Idle;
    private SessionEndReason? _endReason;
    private string? _deviceId;
    private long _illegalEventCount;
    private IDisposable? _graceTimer;
    private long _graceGeneration;
    private bool _disposed;

    public HostSession(
        PadLifecycle? padLifecycle = null,
        IClock? clock = null,
        TimeSpan? linkLostGrace = null)
    {
        if (linkLostGrace is { } grace && grace < TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(linkLostGrace), linkLostGrace, "Link-lost grace cannot be negative.");

        _padLifecycle = padLifecycle;
        _clock = clock;
        _linkLostGrace = linkLostGrace ?? DefaultLinkLostGrace;
    }

    public SessionState State
    {
        get
        {
            lock (_gate)
                return _state;
        }
    }

    public SessionEndReason? EndReason
    {
        get
        {
            lock (_gate)
                return _endReason;
        }
    }

    public string? DeviceId
    {
        get
        {
            lock (_gate)
                return _deviceId;
        }
    }

    public long IllegalEventCount
    {
        get
        {
            lock (_gate)
                return _illegalEventCount;
        }
    }

    public SessionTransition BeginHandshake()
    {
        SessionTransition transition;
        lock (_gate)
        {
            var prev = _state;
            if (prev == SessionState.Idle)
            {
                _state = SessionState.Handshaking;
                transition = new SessionTransition(prev, _state, _endReason, true, PadOutput.None);
            }
            else
            {
                _illegalEventCount++;
                transition = new SessionTransition(prev, _state, _endReason, false, PadOutput.None);
            }
        }

        return transition;
    }

    public SessionTransition OnHandshakeOk(string deviceId) =>
        Apply(SessionEvent.HandshakeOk(deviceId));

    public SessionTransition OnHandshakeFail() =>
        Apply(SessionEvent.HandshakeFail());

    public SessionTransition OnFrameValid(in PadState state) =>
        Apply(SessionEvent.FrameValid(in state));

    public SessionTransition OnWatchdogTimeout() =>
        Apply(SessionEvent.WatchdogTimeout());

    public SessionTransition OnByeReceived(ByeReason reason) =>
        Apply(SessionEvent.ByeReceived(reason));

    public SessionTransition OnByeReceived(SessionEndReason reason) =>
        Apply(SessionEvent.ByeReceived(reason));

    public SessionTransition OnGraceExpired() =>
        Apply(SessionEvent.GraceExpired());

    public SessionTransition OnUserDisconnect() =>
        Apply(SessionEvent.UserDisconnect());

    public SessionTransition OnResume(string deviceId) =>
        Apply(SessionEvent.Resume(deviceId));

    public SessionTransition Apply(in SessionEvent sessionEvent)
    {
        if (sessionEvent.Kind is SessionEventKind.HandshakeOk or SessionEventKind.Resume)
            ArgumentException.ThrowIfNullOrWhiteSpace(sessionEvent.DeviceId);

        SessionTransition transition;
        lock (_gate)
        {
            if (_disposed)
            {
                _illegalEventCount++;
                return new SessionTransition(_state, _state, _endReason, false, PadOutput.None);
            }

            transition = ApplyLocked(in sessionEvent);
        }

        DispatchOutput(transition.Output);
        return transition;
    }

    public void Dispose()
    {
        IDisposable? timer;
        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _graceGeneration++;
            timer = _graceTimer;
            _graceTimer = null;
        }

        timer?.Dispose();
    }

    private SessionTransition ApplyLocked(in SessionEvent sessionEvent)
    {
        var prev = _state;

        switch (prev, sessionEvent.Kind)
        {
            case (SessionState.Handshaking, SessionEventKind.HandshakeOk):
                _deviceId = sessionEvent.DeviceId!;
                _state = SessionState.Active;
                return new SessionTransition(prev, _state, null, true, PadOutput.Start(_deviceId));

            case (SessionState.Handshaking, SessionEventKind.HandshakeFail):
                return TransitionToEndedLocked(prev, SessionEndReason.Error, emitPadEnd: false);

            case (SessionState.Handshaking, SessionEventKind.UserDisconnect):
                return TransitionToEndedLocked(prev, SessionEndReason.User, emitPadEnd: false);

            case (SessionState.Active, SessionEventKind.FrameValid):
            {
                var padState = sessionEvent.PadState;
                return new SessionTransition(prev, _state, null, true, PadOutput.Input(in padState));
            }

            case (SessionState.Active, SessionEventKind.WatchdogTimeout):
                _state = SessionState.LinkLost;
                ScheduleGraceTimerLocked();
                return new SessionTransition(prev, _state, null, true, PadOutput.Neutralize());

            case (SessionState.Active, SessionEventKind.ByeReceived):
                return TransitionToEndedLocked(prev, sessionEvent.EndReason, emitPadEnd: true);

            case (SessionState.Active, SessionEventKind.UserDisconnect):
                return TransitionToEndedLocked(prev, SessionEndReason.User, emitPadEnd: true);

            case (SessionState.LinkLost, SessionEventKind.Resume)
                when string.Equals(_deviceId, sessionEvent.DeviceId, StringComparison.Ordinal):
                CancelGraceTimerLocked();
                _state = SessionState.Active;
                return new SessionTransition(prev, _state, null, true, PadOutput.Start(_deviceId!));

            case (SessionState.LinkLost, SessionEventKind.ByeReceived):
                return TransitionToEndedLocked(prev, sessionEvent.EndReason, emitPadEnd: true);

            case (SessionState.LinkLost, SessionEventKind.GraceExpired):
                return TransitionToEndedLocked(prev, SessionEndReason.LinkLost, emitPadEnd: true);

            case (SessionState.LinkLost, SessionEventKind.UserDisconnect):
                return TransitionToEndedLocked(prev, SessionEndReason.User, emitPadEnd: true);

            default:
                _illegalEventCount++;
                return new SessionTransition(prev, _state, _endReason, false, PadOutput.None);
        }
    }

    private SessionTransition TransitionToEndedLocked(
        SessionState previousState,
        SessionEndReason reason,
        bool emitPadEnd)
    {
        CancelGraceTimerLocked();
        _state = SessionState.Ended;
        _endReason = reason;
        var output = emitPadEnd ? PadOutput.End(reason) : PadOutput.None;
        return new SessionTransition(previousState, _state, _endReason, true, output);
    }

    private void ScheduleGraceTimerLocked()
    {
        CancelGraceTimerLocked();
        if (_clock is null || _disposed)
            return;

        long generation = _graceGeneration;
        IDisposable timer = _clock.Schedule(_linkLostGrace, () => OnGraceTimerElapsed(generation));
        if (_disposed || _state != SessionState.LinkLost || generation != _graceGeneration)
        {
            timer.Dispose();
            return;
        }

        _graceTimer = timer;
    }

    private void CancelGraceTimerLocked()
    {
        _graceGeneration++;
        _graceTimer?.Dispose();
        _graceTimer = null;
    }

    private void OnGraceTimerElapsed(long generation)
    {
        SessionTransition transition;
        lock (_gate)
        {
            if (_disposed || generation != _graceGeneration || _state != SessionState.LinkLost)
                return;

            _graceTimer?.Dispose();
            _graceTimer = null;
            transition = ApplyLocked(SessionEvent.GraceExpired());
        }

        if (transition.Accepted)
            DispatchOutput(transition.Output);
    }

    private void DispatchOutput(in PadOutput output)
    {
        if (_padLifecycle is null)
            return;

        switch (output.Kind)
        {
            case PadOutputKind.Start:
                _padLifecycle.OnSessionStarted(output.DeviceId!);
                break;

            case PadOutputKind.Input:
            {
                var padState = output.PadState;
                _padLifecycle.OnInput(in padState);
                break;
            }

            case PadOutputKind.Neutralize:
                _padLifecycle.OnNeutralize();
                break;

            case PadOutputKind.End:
                _padLifecycle.OnSessionEnded(output.EndReason);
                break;
        }
    }
}
