using System.Net;
using System.Security.Cryptography;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;

namespace PhantomPad.Core.Motion;

public sealed record DsuServerOptions
{
    public ushort Port { get; init; } = DsuConstants.DefaultPort;
    public TimeSpan SubscriptionTimeout { get; init; } = TimeSpan.FromSeconds(5);
    public uint? ServerId { get; init; }
}

public sealed class DsuServer : IMotionSink, IDisposable
{
    private const int MaxSubscribers = 4;

    private readonly ITransport _transport;
    private readonly bool _ownsTransport;
    private readonly IClock _clock;
    private readonly long _timeoutTicks;
    private readonly uint _serverId;
    private readonly DatagramReceiveHandler _onReceiveHandler;
    private readonly Subscriber[] _subscribers = new Subscriber[MaxSubscribers];
    private readonly object _gate = new();

    private bool _sessionActive;
    private bool _lastNotifiedStreaming;
    private int _motionValidState = -1;
    private uint _packetCounter;
    private bool _disposed;

    public DsuServer(IClock clock, DsuServerOptions? options = null)
        : this(CreateLoopbackTransport(options ??= new DsuServerOptions()), clock, options, ownsTransport: true)
    {
    }

    public DsuServer(ITransport transport, IClock clock, DsuServerOptions? options = null)
        : this(transport, clock, options, ownsTransport: false)
    {
    }

    private DsuServer(ITransport transport, IClock clock, DsuServerOptions? options, bool ownsTransport)
    {
        ArgumentNullException.ThrowIfNull(transport);
        ArgumentNullException.ThrowIfNull(clock);

        options ??= new DsuServerOptions();
        if (options.SubscriptionTimeout <= TimeSpan.Zero)
        {
            if (ownsTransport && transport is IDisposable d)
                d.Dispose();
            throw new ArgumentOutOfRangeException(nameof(options), options.SubscriptionTimeout, "SubscriptionTimeout must be positive.");
        }

        if (!IsLoopbackEndPoint(transport.LocalEndPoint))
        {
            if (ownsTransport && transport is IDisposable d)
                d.Dispose();
            throw new ArgumentException("DSU server transport must bind to 127.0.0.1 (IPv4 loopback) only.", nameof(transport));
        }

        _transport = transport;
        _ownsTransport = ownsTransport;
        _clock = clock;
        _timeoutTicks = options.SubscriptionTimeout.Ticks;
        _serverId = options.ServerId ?? GenerateNonZeroServerId();
        _onReceiveHandler = OnDatagramReceived;
    }

    public EndPoint LocalEndPoint => _transport.LocalEndPoint;
    public uint ServerId => _serverId;
    public bool IsSessionActive => Volatile.Read(ref _sessionActive);

    public bool IsStreaming
    {
        get
        {
            long nowTicks = _clock.UtcNow.UtcTicks;
            lock (_gate)
                return ComputeIsStreamingLocked(nowTicks);
        }
    }

    public bool? IsMotionValid
    {
        get
        {
            int state = Volatile.Read(ref _motionValidState);
            return state < 0 ? null : state != 0;
        }
    }

    public event Action<bool>? StreamingChanged;
    public event Action<bool?>? MotionValidChanged;

    public Task RunAsync(CancellationToken cancellationToken = default)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        return _transport.RunAsync(_onReceiveHandler, cancellationToken);
    }

    public void OnSessionStateChanged(bool isActive)
    {
        bool? notifyStreaming = null;
        bool notifyMotionValid = false;
        long nowTicks = _clock.UtcNow.UtcTicks;
        lock (_gate)
        {
            if (_disposed)
                return;

            _sessionActive = isActive;
            if (!isActive)
            {
                _packetCounter = 0;
                if (_motionValidState != -1)
                {
                    Volatile.Write(ref _motionValidState, -1);
                    notifyMotionValid = true;
                }
            }

            bool streaming = ComputeIsStreamingLocked(nowTicks);
            if (streaming != _lastNotifiedStreaming)
            {
                _lastNotifiedStreaming = streaming;
                notifyStreaming = streaming;
            }
        }

        if (notifyStreaming is bool value)
            StreamingChanged?.Invoke(value);
        if (notifyMotionValid)
            MotionValidChanged?.Invoke(null);
    }

    public void OnMotionSample(in MotionSample sample)
    {
        if (_disposed || !Volatile.Read(ref _sessionActive))
            return;

        int nextMotionValid = sample.IsValid ? 1 : 0;
        if (Volatile.Read(ref _motionValidState) != nextMotionValid)
        {
            bool notifyMotionValid = false;
            lock (_gate)
            {
                if (!_disposed && _sessionActive && _motionValidState != nextMotionValid)
                {
                    Volatile.Write(ref _motionValidState, nextMotionValid);
                    notifyMotionValid = true;
                }
            }
            if (notifyMotionValid)
                MotionValidChanged?.Invoke(nextMotionValid != 0);
        }

        if (!sample.IsValid)
            return;

        EndPoint? target0 = null;
        EndPoint? target1 = null;
        EndPoint? target2 = null;
        EndPoint? target3 = null;
        int targetCount = 0;
        uint packetNum = 0;

        long nowTicks = _clock.UtcNow.UtcTicks;
        bool? notifyStreaming = null;
        lock (_gate)
        {
            if (_disposed || !_sessionActive)
                return;

            for (int i = 0; i < MaxSubscribers; i++)
            {
                EndPoint? ep = _subscribers[i].EndPoint;
                if (ep is null)
                    continue;

                if (nowTicks - _subscribers[i].LastSeenTicks >= _timeoutTicks)
                {
                    _subscribers[i] = default;
                    continue;
                }

                switch (targetCount)
                {
                    case 0: target0 = ep; break;
                    case 1: target1 = ep; break;
                    case 2: target2 = ep; break;
                    case 3: target3 = ep; break;
                }
                targetCount++;
            }

            if (targetCount == 0)
            {
                if (_lastNotifiedStreaming)
                {
                    _lastNotifiedStreaming = false;
                    notifyStreaming = false;
                }
            }
            else
            {
                packetNum = _packetCounter++;
            }
        }

        if (notifyStreaming is bool value)
            StreamingChanged?.Invoke(value);

        if (targetCount == 0)
            return;

        DsuMotionAxes axes = DsuMotionConverter.Convert(in sample);
        Span<byte> buf = stackalloc byte[DsuConstants.DataResponseSize];
        if (!DsuCodec.TryWriteDataResponse(buf, _serverId, packetNum, sample.PhoneTimestampUs, in axes, out int written))
            return;

        ReadOnlySpan<byte> frame = buf[..written];
        if (target0 is not null) _transport.Send(frame, target0);
        if (target1 is not null) _transport.Send(frame, target1);
        if (target2 is not null) _transport.Send(frame, target2);
        if (target3 is not null) _transport.Send(frame, target3);
    }

    public void OnDatagramReceived(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint, int interfaceIndex)
    {
        if (_disposed || !IsLoopbackEndPoint(remoteEndPoint))
            return;

        if (!DsuCodec.TryReadRequest(frame, out DsuRequest req))
            return;

        switch (req.MessageType)
        {
            case DsuConstants.VersionMessageType:
            {
                Span<byte> buf = stackalloc byte[DsuConstants.VersionResponseSize];
                if (DsuCodec.TryWriteVersionResponse(buf, _serverId, out int written))
                    _transport.Send(buf[..written], remoteEndPoint);
                break;
            }

            case DsuConstants.InfoMessageType:
            {
                bool active = Volatile.Read(ref _sessionActive);
                Span<byte> buf = stackalloc byte[DsuConstants.InfoResponseSize];
                for (int i = 0; i < req.SlotCount; i++)
                {
                    byte slot = req.GetRequestedSlot(i);
                    if (DsuCodec.TryWriteInfoResponse(buf, _serverId, slot, active, out int written))
                        _transport.Send(buf[..written], remoteEndPoint);
                }
                break;
            }

            case DsuConstants.DataMessageType:
                if (MatchesSlot0(in req))
                    SubscribeOrRefresh(remoteEndPoint);
                break;
        }
    }

    public void Dispose()
    {
        bool notifyStop = false;
        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _sessionActive = false;
            if (_lastNotifiedStreaming)
            {
                _lastNotifiedStreaming = false;
                notifyStop = true;
            }
            Array.Clear(_subscribers);
        }

        if (notifyStop)
            StreamingChanged?.Invoke(false);

        if (_ownsTransport && _transport is IDisposable d)
            d.Dispose();
    }

    private void SubscribeOrRefresh(EndPoint remoteEndPoint)
    {
        int port = ((IPEndPoint)remoteEndPoint).Port;
        long nowTicks = _clock.UtcNow.UtcTicks;
        bool? notifyStreaming = null;

        lock (_gate)
        {
            if (_disposed)
                return;

            int freeIdx = -1;
            int oldestIdx = 0;
            long oldestTicks = long.MaxValue;
            bool updatedExisting = false;

            for (int i = 0; i < MaxSubscribers; i++)
            {
                EndPoint? existing = _subscribers[i].EndPoint;
                if (existing is null)
                {
                    if (freeIdx < 0)
                        freeIdx = i;
                    continue;
                }

                if (_subscribers[i].Port == port)
                {
                    _subscribers[i] = new Subscriber(remoteEndPoint, port, nowTicks);
                    updatedExisting = true;
                    break;
                }

                if (nowTicks - _subscribers[i].LastSeenTicks >= _timeoutTicks)
                {
                    _subscribers[i] = default;
                    if (freeIdx < 0)
                        freeIdx = i;
                    continue;
                }

                if (_subscribers[i].LastSeenTicks < oldestTicks)
                {
                    oldestTicks = _subscribers[i].LastSeenTicks;
                    oldestIdx = i;
                }
            }

            if (!updatedExisting)
            {
                int idx = freeIdx >= 0 ? freeIdx : oldestIdx;
                _subscribers[idx] = new Subscriber(remoteEndPoint, port, nowTicks);
            }

            bool streaming = ComputeIsStreamingLocked(nowTicks);
            if (streaming != _lastNotifiedStreaming)
            {
                _lastNotifiedStreaming = streaming;
                notifyStreaming = streaming;
            }
        }

        if (notifyStreaming is bool value)
            StreamingChanged?.Invoke(value);
    }

    private bool ComputeIsStreamingLocked(long nowTicks)
    {
        if (_disposed || !_sessionActive)
            return false;

        for (int i = 0; i < MaxSubscribers; i++)
        {
            if (_subscribers[i].EndPoint is not null &&
                nowTicks - _subscribers[i].LastSeenTicks < _timeoutTicks)
            {
                return true;
            }
        }

        return false;
    }

    private static bool MatchesSlot0(in DsuRequest req)
    {
        if ((req.DataFlags & DsuConstants.DataFlagSlot) != 0 && req.DataSlot != 0)
            return false;

        if ((req.DataFlags & DsuConstants.DataFlagMac) != 0 && !req.MatchesMac(DsuConstants.Slot0Mac))
            return false;

        return true;
    }

    private static bool IsLoopbackEndPoint(EndPoint endPoint) =>
        endPoint is IPEndPoint ip && ip.Address.Equals(IPAddress.Loopback);

    private static UdpTransport CreateLoopbackTransport(DsuServerOptions options) =>
        new(new IPEndPoint(IPAddress.Loopback, options.Port));

    private static uint GenerateNonZeroServerId()
    {
        uint id = (uint)RandomNumberGenerator.GetInt32(1, int.MaxValue);
        return id == 0 ? 1u : id;
    }

    private readonly record struct Subscriber(EndPoint? EndPoint, int Port, long LastSeenTicks);
}
