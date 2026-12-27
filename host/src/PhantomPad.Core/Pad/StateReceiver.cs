using System.Numerics;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Time;

namespace PhantomPad.Core.Pad;

public sealed class StateReceiver : IDisposable
{
    private readonly IClock _clock;
    private readonly long _tapHoldTicks;
    private readonly long _watchdogTicks;
    private readonly object _gate = new();
    private readonly long[] _latchExpiryTicks = new long[16];
    private readonly Action _watchdogCallback;
    private readonly Action _tapCallback;

    private ulong _newestCounter;
    private ulong _pendingNonStateCounters;
    private uint _rxReceived;
    private uint _rxLost;
    private uint _rxOutOfOrder;

    private PadState _lastRawState = PadState.Neutral;
    private PadState _lastEmittedState = PadState.Neutral;
    private ushort _activeLatchMask;

    private IDisposable? _watchdogTimer;
    private bool _watchdogArmed;
    private long _watchdogDueTicks;

    private IDisposable? _tapTimer;
    private bool _disposed;

    public StateReceiver(IClock clock, StateReceiverOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(clock);
        options ??= new StateReceiverOptions();

        if (options.TapHoldMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.TapHoldMs, "TapHoldMs cannot be negative.");
        if (options.WatchdogMs <= 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.WatchdogMs, "WatchdogMs must be positive.");

        _clock = clock;
        _tapHoldTicks = TimeSpan.FromMilliseconds(options.TapHoldMs).Ticks;
        _watchdogTicks = TimeSpan.FromMilliseconds(options.WatchdogMs).Ticks;
        _watchdogCallback = OnWatchdogElapsed;
        _tapCallback = OnTapHoldElapsed;
    }

    public event Action<PadState>? StateReady;

    public event Action? Neutralize;

    public event Action<ulong>? Acked;

    public ulong NewestCounter
    {
        get { lock (_gate) return _newestCounter; }
    }

    public uint RxReceived
    {
        get { lock (_gate) return _rxReceived; }
    }

    public uint RxLost
    {
        get { lock (_gate) return _rxLost; }
    }

    public uint RxOutOfOrder
    {
        get { lock (_gate) return _rxOutOfOrder; }
    }

    public PadState CurrentState
    {
        get { lock (_gate) return _lastEmittedState; }
    }

    public void NoteNonStateCounter(ulong counter)
    {
        lock (_gate)
        {
            if (_disposed || counter == 0 || counter <= _newestCounter)
                return;

            _pendingNonStateCounters++;
        }
    }

    public bool Receive(in FrameHeader header, in StatePayload payload)
    {
        if (header.Type != MessageType.State)
            return false;

        PadState stateToEmit = default;
        ulong ackCounter = 0;
        var accepted = false;

        lock (_gate)
        {
            if (_disposed)
                return false;

            if (header.Counter <= _newestCounter)
            {
                if (header.Counter > 0 && header.Counter < _newestCounter)
                    _rxOutOfOrder++;

                return false;
            }

            if (_newestCounter > 0 && header.Counter > _newestCounter + 1)
            {
                ulong gap = header.Counter - _newestCounter - 1;
                if (gap > _pendingNonStateCounters)
                    _rxLost += (uint)(gap - _pendingNonStateCounters);
            }

            _pendingNonStateCounters = 0;
            _newestCounter = header.Counter;
            _rxReceived++;

            long nowTicks = _clock.UtcNow.UtcTicks;
            PadState rawState = payload.ToPadState();
            _lastRawState = rawState;

            UpdateTapLatchesLocked(payload.Latch, rawState.Buttons, nowTicks);
            stateToEmit = CombineState(rawState, _activeLatchMask);
            _lastEmittedState = stateToEmit;
            ackCounter = header.Counter;

            _watchdogDueTicks = nowTicks + _watchdogTicks;
            _watchdogArmed = true;
            _watchdogTimer ??= _clock.Schedule(TimeSpan.FromTicks(_watchdogTicks), _watchdogCallback);

            accepted = true;
        }

        if (accepted)
        {
            StateReady?.Invoke(stateToEmit);
            Acked?.Invoke(ackCounter);
        }

        return accepted;
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _watchdogArmed = false;
            _activeLatchMask = 0;
            _pendingNonStateCounters = 0;
            _watchdogTimer?.Dispose();
            _watchdogTimer = null;
            _tapTimer?.Dispose();
            _tapTimer = null;
        }
    }

    private void UpdateTapLatchesLocked(PadButtons latch, PadButtons downButtons, long nowTicks)
    {
        if (_tapHoldTicks <= 0)
        {
            _activeLatchMask = 0;
            return;
        }

        ushort validLatch = (ushort)((ushort)latch & ProtocolConstants.ValidButtonMask);
        ushort newlyLatched = (ushort)(validLatch & ~(ushort)downButtons);
        ushort scanMask = (ushort)(_activeLatchMask | newlyLatched);

        ushort effectiveLatch = 0;
        long earliestExpiry = long.MaxValue;
        long newExpiry = nowTicks + _tapHoldTicks;

        while (scanMask != 0)
        {
            int bit = BitOperations.TrailingZeroCount(scanMask);
            ushort flag = (ushort)(1 << bit);
            scanMask &= (ushort)~flag;

            if ((newlyLatched & flag) != 0)
                _latchExpiryTicks[bit] = newExpiry;

            long expiry = _latchExpiryTicks[bit];
            if (expiry > nowTicks)
            {
                effectiveLatch |= flag;
                if (expiry < earliestExpiry)
                    earliestExpiry = expiry;
            }
            else
            {
                _latchExpiryTicks[bit] = 0;
            }
        }

        _activeLatchMask = effectiveLatch;

        if (_activeLatchMask != 0 && _tapTimer is null)
            _tapTimer = _clock.Schedule(TimeSpan.FromTicks(earliestExpiry - nowTicks), _tapCallback);
    }

    private void OnTapHoldElapsed()
    {
        PadState stateToEmit = default;
        var emitState = false;

        lock (_gate)
        {
            if (_disposed || _activeLatchMask == 0)
            {
                _tapTimer?.Dispose();
                _tapTimer = null;
                return;
            }

            long nowTicks = _clock.UtcNow.UtcTicks;
            ushort remainingMask = 0;
            long earliestExpiry = long.MaxValue;
            ushort scanMask = _activeLatchMask;

            while (scanMask != 0)
            {
                int bit = BitOperations.TrailingZeroCount(scanMask);
                ushort flag = (ushort)(1 << bit);
                scanMask &= (ushort)~flag;

                long expiry = _latchExpiryTicks[bit];
                if (expiry > nowTicks)
                {
                    remainingMask |= flag;
                    if (expiry < earliestExpiry)
                        earliestExpiry = expiry;
                }
                else
                {
                    _latchExpiryTicks[bit] = 0;
                }
            }

            _activeLatchMask = remainingMask;
            _tapTimer?.Dispose();
            _tapTimer = _activeLatchMask != 0
                ? _clock.Schedule(TimeSpan.FromTicks(earliestExpiry - nowTicks), _tapCallback)
                : null;

            PadState effective = CombineState(_lastRawState, _activeLatchMask);
            if (effective != _lastEmittedState)
            {
                _lastEmittedState = effective;
                stateToEmit = effective;
                emitState = true;
            }
        }

        if (emitState)
            StateReady?.Invoke(stateToEmit);
    }

    private void OnWatchdogElapsed()
    {
        var emitNeutralize = false;

        lock (_gate)
        {
            if (_disposed || !_watchdogArmed)
            {
                _watchdogTimer?.Dispose();
                _watchdogTimer = null;
                return;
            }

            long nowTicks = _clock.UtcNow.UtcTicks;
            long remainingTicks = _watchdogDueTicks - nowTicks;
            if (remainingTicks > 0)
            {
                _watchdogTimer?.Dispose();
                _watchdogTimer = _clock.Schedule(TimeSpan.FromTicks(remainingTicks), _watchdogCallback);
                return;
            }

            _watchdogTimer?.Dispose();
            _watchdogTimer = null;
            _watchdogArmed = false;

            _activeLatchMask = 0;
            _pendingNonStateCounters = 0;
            Array.Clear(_latchExpiryTicks);
            _tapTimer?.Dispose();
            _tapTimer = null;

            _lastRawState = PadState.Neutral;
            _lastEmittedState = PadState.Neutral;
            emitNeutralize = true;
        }

        if (emitNeutralize)
            Neutralize?.Invoke();
    }

    private static PadState CombineState(in PadState rawState, ushort latchMask) =>
        latchMask == 0
            ? rawState
            : rawState with { Buttons = rawState.Buttons | (PadButtons)latchMask };
}
