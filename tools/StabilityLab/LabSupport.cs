using PhantomPad.Core.Pad;
using PhantomPad.Core.Time;
using PhantomPad.Core.Trust;

namespace PhantomPad.Tools.StabilityLab;

public sealed class LabVirtualPad(IClock clock) : IVirtualPad
{
    private readonly IClock _clock = clock;
    private readonly object _gate = new();

    private PadState _currentState = PadState.Neutral;
    private bool _isPlugged;
    private long _submitCount;
    private long _errorCount;
    private long _lastSubmitTicks;
    private long _lastNonNeutralTicks;
    private long _lastNeutralTransitionTicks;
    private long _maxGapTicks;

    public bool IsPlugged { get { lock (_gate) return _isPlugged; } }
    public PadState CurrentState { get { lock (_gate) return _currentState; } }
    public long SubmitCount { get { lock (_gate) return _submitCount; } }
    public long ErrorCount { get { lock (_gate) return _errorCount; } }
    public long LastNonNeutralTicks { get { lock (_gate) return _lastNonNeutralTicks; } }
    public long LastNeutralTransitionTicks { get { lock (_gate) return _lastNeutralTransitionTicks; } }
    public double MaxGapMs { get { lock (_gate) return (double)_maxGapTicks / TimeSpan.TicksPerMillisecond; } }

    public event Action<byte, byte>? Rumble { add { } remove { } }

    public void ResetStats()
    {
        lock (_gate)
        {
            _submitCount = 0;
            _errorCount = 0;
            _lastSubmitTicks = 0;
            _lastNeutralTransitionTicks = 0;
            _maxGapTicks = 0;
        }
    }

    public PadResult Plug()
    {
        lock (_gate)
        {
            _isPlugged = true;
            _currentState = PadState.Neutral;
        }
        return PadResult.Ok();
    }

    public void Unplug()
    {
        lock (_gate)
        {
            _isPlugged = false;
            _currentState = PadState.Neutral;
        }
    }

    public PadResult Submit(in PadState state)
    {
        long now = _clock.UtcNow.UtcTicks;
        lock (_gate)
        {
            if (!_isPlugged)
            {
                _errorCount++;
                return PadResult.Fail(PadError.NotPlugged);
            }

            if (_lastSubmitTicks != 0)
            {
                long gap = now - _lastSubmitTicks;
                if (gap > _maxGapTicks)
                    _maxGapTicks = gap;
            }
            _lastSubmitTicks = now;
            _submitCount++;

            bool wasNeutral = _currentState == PadState.Neutral;
            bool isNeutral = state == PadState.Neutral;
            if (!isNeutral)
                _lastNonNeutralTicks = now;
            else if (!wasNeutral)
                _lastNeutralTransitionTicks = now;

            _currentState = state;
        }
        return PadResult.Ok();
    }

    public void Dispose() => Unplug();
}

public sealed class LabTrustedStore : ITrustedStore
{
    private readonly List<TrustedDeviceRecord> _devices = [];
    private HostIdentityKeyPair? _identity;

    public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }

    public IReadOnlyList<TrustedDeviceRecord> GetDevices() => [.. _devices];

    public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record)
    {
        record = _devices.FirstOrDefault(d => d.DeviceId == deviceId);
        return record is not null;
    }

    public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
    {
        foreach (TrustedDeviceRecord d in _devices)
        {
            if (publicKey.SequenceEqual(d.PublicKey))
            {
                record = d;
                return true;
            }
        }
        record = null;
        return false;
    }

    public void SaveDevice(TrustedDeviceRecord record)
    {
        _devices.RemoveAll(d => d.DeviceId == record.DeviceId);
        _devices.Add(record);
    }

    public bool RevokeDevice(string deviceId) => false;
    public bool ForgetDevice(string deviceId) => false;
    public HostIdentityKeyPair? GetHostIdentity() => _identity;
    public void SaveHostIdentity(HostIdentityKeyPair identity) => _identity = identity;

    public HostIdentityKeyPair GetOrCreateHostIdentity()
    {
        if (_identity is null)
        {
            using var kp = PhantomPad.Core.Session.SecureSession.GenerateStaticKeyPair();
            _identity = new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
        }
        return _identity;
    }

    public bool DeleteHostIdentity()
    {
        _identity = null;
        return true;
    }
}
