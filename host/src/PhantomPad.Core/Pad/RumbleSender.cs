using PhantomPad.Core.Protocol;
using PhantomPad.Core.Time;

namespace PhantomPad.Core.Pad;

public sealed record RumbleSenderOptions
{
    public int MinSendIntervalMs { get; init; } = 34;
    public ushort DurationMs { get; init; } = 150;
    public int KeepaliveIntervalMs { get; init; } = 100;
}

/// <summary>
/// Coalesces pad rumble updates (latest-wins), rate-limits to at most 30 Hz,
/// and re-sends active rumble frames so a lost stop frame cannot leave the phone vibrating.
/// </summary>
public sealed class RumbleSender : IDisposable
{
    private const long NoSendTicks = long.MinValue;

    private readonly IClock _clock;
    private readonly Action<RumblePayload> _sendRumble;
    private readonly long _minIntervalTicks;
    private readonly ushort _durationMs;
    private readonly TimeSpan _keepaliveInterval;
    private readonly object _gate = new();

    private IDisposable? _sendTimer;
    private IDisposable? _keepaliveTimer;
    private ushort _latestLeft;
    private ushort _latestRight;
    private ushort _lastSentLeft;
    private ushort _lastSentRight;
    private bool _hasPending;
    private long _lastSendTicks = NoSendTicks;
    private bool _disposed;

    public RumbleSender(IClock clock, Action<RumblePayload> sendRumble, RumbleSenderOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(clock);
        ArgumentNullException.ThrowIfNull(sendRumble);

        options ??= new RumbleSenderOptions();
        if (options.MinSendIntervalMs <= 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.MinSendIntervalMs, "MinSendIntervalMs must be positive.");
        if (options.DurationMs == 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.DurationMs, "DurationMs must be positive.");
        if (options.KeepaliveIntervalMs <= 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.KeepaliveIntervalMs, "KeepaliveIntervalMs must be positive.");

        _clock = clock;
        _sendRumble = sendRumble;
        _minIntervalTicks = TimeSpan.FromMilliseconds(options.MinSendIntervalMs).Ticks;
        _durationMs = options.DurationMs;
        _keepaliveInterval = TimeSpan.FromMilliseconds(options.KeepaliveIntervalMs);
    }

    public static ushort ScaleMotorByteToUShort(byte value) => (ushort)(value * 257);

    public void Update(byte largeMotor, byte smallMotor)
    {
        ushort left = ScaleMotorByteToUShort(largeMotor);
        ushort right = ScaleMotorByteToUShort(smallMotor);
        RumblePayload? toSend = null;

        lock (_gate)
        {
            if (_disposed)
                return;

            _latestLeft = left;
            _latestRight = right;
            _hasPending = true;

            if (_sendTimer is not null)
                return;

            long nowTicks = _clock.UtcNow.UtcTicks;
            if (_lastSendTicks != NoSendTicks)
            {
                long elapsedTicks = nowTicks - _lastSendTicks;
                if (elapsedTicks < _minIntervalTicks)
                {
                    _sendTimer = _clock.Schedule(TimeSpan.FromTicks(_minIntervalTicks - elapsedTicks), OnSendTimer);
                    return;
                }
            }

            toSend = PrepareSendLocked(nowTicks);
        }

        if (toSend is { } payload)
            _sendRumble(payload);
    }

    public void Stop(bool sendZero = true)
    {
        RumblePayload? toSend = null;

        lock (_gate)
        {
            _sendTimer?.Dispose();
            _sendTimer = null;
            _keepaliveTimer?.Dispose();
            _keepaliveTimer = null;
            _hasPending = false;

            bool wasActive = _lastSentLeft != 0 || _lastSentRight != 0 || _latestLeft != 0 || _latestRight != 0;
            _latestLeft = 0;
            _latestRight = 0;
            _lastSentLeft = 0;
            _lastSentRight = 0;
            _lastSendTicks = NoSendTicks;

            if (sendZero && wasActive && !_disposed)
                toSend = new RumblePayload(0, 0, 0);
        }

        if (toSend is { } payload)
            _sendRumble(payload);
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed)
                return;
            _disposed = true;
            _sendTimer?.Dispose();
            _sendTimer = null;
            _keepaliveTimer?.Dispose();
            _keepaliveTimer = null;
            _hasPending = false;
        }
    }

    private void OnSendTimer()
    {
        RumblePayload? toSend = null;

        lock (_gate)
        {
            _sendTimer?.Dispose();
            _sendTimer = null;

            if (_disposed || !_hasPending)
                return;

            toSend = PrepareSendLocked(_clock.UtcNow.UtcTicks);
        }

        if (toSend is { } payload)
            _sendRumble(payload);
    }

    private void OnKeepaliveTimer()
    {
        RumblePayload? toSend = null;

        lock (_gate)
        {
            _keepaliveTimer?.Dispose();
            _keepaliveTimer = null;

            if (_disposed || (_lastSentLeft == 0 && _lastSentRight == 0))
                return;

            if (_sendTimer is not null && _hasPending)
                return;

            long nowTicks = _clock.UtcNow.UtcTicks;
            if (_lastSendTicks != NoSendTicks)
            {
                long elapsedTicks = nowTicks - _lastSendTicks;
                if (elapsedTicks < _minIntervalTicks)
                {
                    _keepaliveTimer = _clock.Schedule(TimeSpan.FromTicks(_minIntervalTicks - elapsedTicks), OnKeepaliveTimer);
                    return;
                }
            }

            _lastSendTicks = nowTicks;
            toSend = new RumblePayload(_lastSentLeft, _lastSentRight, _durationMs);
            _keepaliveTimer = _clock.Schedule(_keepaliveInterval, OnKeepaliveTimer);
        }

        if (toSend is { } payload)
            _sendRumble(payload);
    }

    private RumblePayload PrepareSendLocked(long nowTicks)
    {
        _hasPending = false;
        _lastSendTicks = nowTicks;
        _lastSentLeft = _latestLeft;
        _lastSentRight = _latestRight;

        _keepaliveTimer?.Dispose();
        _keepaliveTimer = null;

        if (_lastSentLeft == 0 && _lastSentRight == 0)
            return new RumblePayload(0, 0, 0);

        _keepaliveTimer = _clock.Schedule(_keepaliveInterval, OnKeepaliveTimer);
        return new RumblePayload(_lastSentLeft, _lastSentRight, _durationMs);
    }
}
