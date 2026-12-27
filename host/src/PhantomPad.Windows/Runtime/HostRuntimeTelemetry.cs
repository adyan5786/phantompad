using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;

namespace PhantomPad.Windows.Runtime;

public readonly record struct LiveTelemetrySnapshot(
    PadState State,
    MotionSample Motion,
    PadFeedback Feedback);

/// <summary>
/// Lock-free, zero-allocation seqlock buffer holding the latest live telemetry snapshot for UI visualization.
/// </summary>
internal sealed class LiveTelemetryBuffer
{
    private readonly Lock _writeGate = new();
    private int _sequence;
    private PadState _state = PadState.Neutral;
    private MotionSample _motion;
    private PadFeedback _feedback;

    public void UpdateState(in PadState state)
    {
        lock (_writeGate)
        {
            int seq = _sequence;
            Volatile.Write(ref _sequence, seq + 1);
            _state = state;
            Volatile.Write(ref _sequence, seq + 2);
        }
    }

    public void UpdateMotion(in MotionSample motion)
    {
        lock (_writeGate)
        {
            int seq = _sequence;
            Volatile.Write(ref _sequence, seq + 1);
            _motion = motion;
            Volatile.Write(ref _sequence, seq + 2);
        }
    }

    public void UpdateFeedback(in PadFeedback feedback)
    {
        lock (_writeGate)
        {
            int seq = _sequence;
            Volatile.Write(ref _sequence, seq + 1);
            _feedback = feedback;
            Volatile.Write(ref _sequence, seq + 2);
        }
    }

    public void Reset()
    {
        lock (_writeGate)
        {
            int seq = _sequence;
            Volatile.Write(ref _sequence, seq + 1);
            _state = PadState.Neutral;
            _motion = default;
            _feedback = default;
            Volatile.Write(ref _sequence, seq + 2);
        }
    }

    public LiveTelemetrySnapshot Read()
    {
        var spin = new SpinWait();
        while (true)
        {
            int seq1 = Volatile.Read(ref _sequence);
            if ((seq1 & 1) != 0)
            {
                spin.SpinOnce();
                continue;
            }

            var snapshot = new LiveTelemetrySnapshot(_state, _motion, _feedback);
            Thread.MemoryBarrier();
            if (Volatile.Read(ref _sequence) == seq1)
                return snapshot;
        }
    }
}

/// <summary>
/// Stable IVirtualPad wrapper whose inner pad can be swapped cleanly when ControllerType changes.
/// </summary>
internal sealed class ManagedVirtualPad : IVirtualPad
{
    private readonly LiveTelemetryBuffer _telemetry;
    private IVirtualPad _inner;
    private bool _disposed;

    public ManagedVirtualPad(IVirtualPad initialPad, LiveTelemetryBuffer telemetry)
    {
        ArgumentNullException.ThrowIfNull(initialPad);
        ArgumentNullException.ThrowIfNull(telemetry);

        _inner = initialPad;
        _telemetry = telemetry;
        Attach(_inner);
    }

    public IVirtualPad Inner => Volatile.Read(ref _inner);

    public bool IsPlugged => Inner.IsPlugged;

    public event Action<byte, byte>? Rumble;

    public event Action<PadFeedback>? Feedback;

    public PadResult Plug() => Inner.Plug();

    public void Unplug() => Inner.Unplug();

    public PadResult Submit(in PadState state)
    {
        _telemetry.UpdateState(in state);
        return Inner.Submit(in state);
    }

    public void SubmitMotion(in MotionSample sample)
    {
        _telemetry.UpdateMotion(in sample);
        Inner.SubmitMotion(in sample);
    }

    public IVirtualPad Swap(IVirtualPad nextPad)
    {
        ArgumentNullException.ThrowIfNull(nextPad);
        ObjectDisposedException.ThrowIf(_disposed, this);

        IVirtualPad previous = Interlocked.Exchange(ref _inner, nextPad);
        Detach(previous);
        Attach(nextPad);
        _telemetry.Reset();
        return previous;
    }

    public void Dispose()
    {
        if (_disposed)
            return;

        _disposed = true;
        IVirtualPad current = _inner;
        Detach(current);
        current.Dispose();
    }

    private void Attach(IVirtualPad pad)
    {
        pad.Rumble += OnInnerRumble;
        pad.Feedback += OnInnerFeedback;
    }

    private void Detach(IVirtualPad pad)
    {
        pad.Rumble -= OnInnerRumble;
        pad.Feedback -= OnInnerFeedback;
    }

    private void OnInnerRumble(byte largeMotor, byte smallMotor) =>
        Rumble?.Invoke(largeMotor, smallMotor);

    private void OnInnerFeedback(PadFeedback feedback)
    {
        _telemetry.UpdateFeedback(in feedback);
        Feedback?.Invoke(feedback);
    }
}

/// <summary>
/// Forwards incoming motion samples to both an optional IMotionSink (DSU) and the active IVirtualPad.
/// </summary>
internal sealed class CompositeMotionSink(IMotionSink? dsuSink, IVirtualPad pad) : IMotionSink
{
    private IMotionSink? _dsuSink = dsuSink;

    public void SetDsuSink(IMotionSink? dsuSink) =>
        Volatile.Write(ref _dsuSink, dsuSink);

    public void OnSessionStateChanged(bool isActive) =>
        Volatile.Read(ref _dsuSink)?.OnSessionStateChanged(isActive);

    public void OnMotionSample(in MotionSample sample)
    {
        Volatile.Read(ref _dsuSink)?.OnMotionSample(in sample);
        pad.SubmitMotion(in sample);
    }
}
