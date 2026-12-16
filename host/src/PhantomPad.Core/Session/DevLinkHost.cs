#if DEV_INSECURE_LINK
using System.Buffers.Binary;
using System.Net;
using System.Security.Cryptography;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;

namespace PhantomPad.Core.Session;

public readonly record struct DevLinkStats(long FramesPerSec, long StaleDrops, double LongestGapMs);

public sealed class DevLinkHost : IDisposable
{
    private const long NoAckSentTicks = long.MinValue;
    private static readonly TimeSpan DefaultAckInterval = TimeSpan.FromMilliseconds(50);

    private readonly ITransport _transport;
    private readonly IVirtualPad _pad;
    private readonly IClock _clock;
    private readonly IMotionSink? _motionSink;
    private readonly PadLifecycle _padLifecycle;
    private readonly StateReceiverOptions _receiverOptions;
    private readonly IHostLoadMonitor _hostLoadMonitor;
    private readonly long _ackIntervalTicks;
    private readonly TimeSpan _linkLostGrace;
    private readonly Bytes16 _hostId;
    private readonly LossWindowCalculator _lossWindow = new(10);
    private readonly IntervalGapTracker _ackSendTracker = new();
    private readonly object _gate = new();

    private HostSession _hostSession;
    private StateReceiver? _stateReceiver;
    private IDisposable? _linkLossTimer;
    private long _generation;
    private uint _sessionId;
    private Bytes16 _clientId;
    private string? _deviceId;
    private ProtocolCapabilities _capabilities;
    private ushort _negotiatedTickHz;
    private long _hostTxCounter;
    private long _lastStateAckTicks = NoAckSentTicks;
    private bool _disposed;

    private long _intervalFrames;
    private long _intervalStaleDrops;
    private long _intervalMaxGapTicks;
    private long _lastFrameTicks;

    public DevLinkHost(
        ITransport transport,
        IVirtualPad pad,
        IClock clock,
        StateReceiverOptions? receiverOptions = null,
        PadLifecycleOptions? lifecycleOptions = null,
        IHostLoadMonitor? hostLoadMonitor = null,
        TimeSpan? ackInterval = null,
        IMotionSink? motionSink = null)
    {
        ArgumentNullException.ThrowIfNull(transport);
        ArgumentNullException.ThrowIfNull(pad);
        ArgumentNullException.ThrowIfNull(clock);

        TimeSpan effectiveAckInterval = ackInterval ?? DefaultAckInterval;
        if (effectiveAckInterval < TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(ackInterval), effectiveAckInterval, "Ack interval cannot be negative.");

        _transport = transport;
        _pad = pad;
        _clock = clock;
        _motionSink = motionSink;
        _receiverOptions = receiverOptions ?? new StateReceiverOptions();
        _hostLoadMonitor = hostLoadMonitor ?? new ProcessHostLoadMonitor(clock);
        _ackIntervalTicks = effectiveAckInterval.Ticks;

        PadLifecycleOptions effectiveLifecycle = lifecycleOptions ?? new PadLifecycleOptions();
        _linkLostGrace = effectiveLifecycle.LinkLostGrace;
        _padLifecycle = new PadLifecycle(pad, clock, effectiveLifecycle with { LinkLostGrace = TimeSpan.Zero });
        _hostSession = new HostSession(_padLifecycle);

        Span<byte> hostIdBytes = stackalloc byte[Bytes16.Size];
        RandomNumberGenerator.Fill(hostIdBytes);
        Bytes16.TryFrom(hostIdBytes, out _hostId);
    }

    public PadLifecycle PadLifecycle => _padLifecycle;

    public SessionState SessionState => _hostSession.State;

    public uint SessionId
    {
        get
        {
            lock (_gate)
                return _sessionId;
        }
    }

    public bool IsPlugged => _padLifecycle.IsPlugged;

    public DevLinkStats TakeStatsSnapshot()
    {
        long frames = Interlocked.Exchange(ref _intervalFrames, 0);
        long stale = Interlocked.Exchange(ref _intervalStaleDrops, 0);
        long maxGapTicks = Interlocked.Exchange(ref _intervalMaxGapTicks, 0);
        return new DevLinkStats(frames, stale, (double)maxGapTicks / TimeSpan.TicksPerMillisecond);
    }

    public HostStatsSample TakeStatsSample()
    {
        DevLinkStats baseStats = TakeStatsSnapshot();

        StateReceiver? receiver;
        lock (_gate)
            receiver = _stateReceiver;

        uint rxReceived = receiver?.RxReceived ?? 0;
        uint rxLost = receiver?.RxLost ?? 0;
        uint rxOutOfOrder = receiver?.RxOutOfOrder ?? 0;
        double lossPct;
        lock (_lossWindow)
            lossPct = _lossWindow.UpdateCumulative(rxReceived, rxLost);

        long acksSent = _ackSendTracker.TakeCountAndReset();
        double ackSendGapMaxMs = _ackSendTracker.TakeMaxGapMsAndReset();
        byte hostLoadPct = _hostLoadMonitor.SampleLoadPct();
        return new HostStatsSample(
            _clock.UtcNow,
            baseStats.FramesPerSec,
            baseStats.StaleDrops,
            baseStats.LongestGapMs,
            rxReceived,
            rxLost,
            rxOutOfOrder,
            lossPct,
            hostLoadPct,
            acksSent,
            ackSendGapMaxMs);
    }

    public void OnDatagramReceived(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint, int interfaceIndex)
    {
        if (_disposed)
            return;

        if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out ReadOnlySpan<byte> payload, out _))
            return;

        if ((header.Flags & FrameFlags.Encrypted) != 0)
            return;

        switch (header.Type)
        {
            case MessageType.Hello:
                HandleHello(in header, payload, remoteEndPoint);
                break;

            case MessageType.State:
                HandleState(in header, payload, remoteEndPoint);
                break;

            case MessageType.Ping:
                HandlePing(in header, payload, remoteEndPoint);
                break;

            case MessageType.Bye:
                HandleBye(in header, payload, remoteEndPoint);
                break;
        }
    }

    public void Dispose()
    {
        StateReceiver? receiverToDispose;
        IDisposable? timerToDispose;

        lock (_gate)
        {
            if (_disposed)
                return;

            _disposed = true;
            _generation++;
            receiverToDispose = _stateReceiver;
            _stateReceiver = null;
            timerToDispose = _linkLossTimer;
            _linkLossTimer = null;
        }

        timerToDispose?.Dispose();
        _motionSink?.OnSessionStateChanged(false);
        receiverToDispose?.Dispose();
        _padLifecycle.Dispose();
    }

    private void HandleHello(in FrameHeader header, ReadOnlySpan<byte> payload, EndPoint remoteEndPoint)
    {
        if (header.SessionId != 0 ||
            (header.Flags & FrameFlags.Reliable) != 0 ||
            !FrameReader.TryReadHello(payload, out HelloPayload hello, out _))
        {
            return;
        }

        byte selectedVersion = Math.Min(hello.MaxVersion, ProtocolConstants.Version1);
        if (Math.Max(hello.MinVersion, ProtocolConstants.Version1) > selectedVersion)
        {
            SendError(ProtocolErrorCode.UnsupportedVersion, in header, remoteEndPoint);
            return;
        }

        HostSession? sessionToDisconnect = null;
        StateReceiver? oldReceiver = null;
        IDisposable? oldTimer = null;
        var sendBusy = false;
        uint sessionId = 0;
        ulong counter = 0;
        ProtocolCapabilities caps = ProtocolCapabilities.None;
        ushort tickHz = 0;

        lock (_gate)
        {
            if (_disposed)
                return;

            SessionState currentState = _hostSession.State;
            if (currentState == SessionState.Handshaking && hello.ClientId == _clientId)
            {
                sessionId = _sessionId;
                caps = _capabilities;
                tickHz = _negotiatedTickHz;
                counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
            }
            else if (currentState == SessionState.Active && hello.ClientId != _clientId)
            {
                sendBusy = true;
            }
            else
            {
                if (currentState is SessionState.Active or SessionState.LinkLost)
                    sessionToDisconnect = _hostSession;

                oldReceiver = _stateReceiver;
                oldTimer = _linkLossTimer;
                _linkLossTimer = null;

                long gen = ++_generation;
                var receiver = new StateReceiver(_clock, _receiverOptions);
                var session = new HostSession(_padLifecycle);
                session.BeginHandshake();

                sessionId = NextNonZeroSessionId();
                caps = hello.Capabilities & ProtocolCapabilities.Rumble;
                tickHz = hello.PreferredTickHz is >= ProtocolConstants.MinInputRateHz and <= ProtocolConstants.MaxInputRateHz
                    ? hello.PreferredTickHz
                    : (ushort)125;

                string deviceId = FormatClientId(hello.ClientId);
                receiver.StateReady += state => OnStateReady(gen, session, deviceId, in state);
                receiver.Neutralize += () => OnWatchdogNeutralize(gen, session);

                _hostSession = session;
                _stateReceiver = receiver;
                _sessionId = sessionId;
                _clientId = hello.ClientId;
                _deviceId = deviceId;
                _capabilities = caps;
                _negotiatedTickHz = tickHz;
                _hostTxCounter = 1;
                counter = 1;
                Interlocked.Exchange(ref _lastFrameTicks, 0);
                Interlocked.Exchange(ref _lastStateAckTicks, NoAckSentTicks);
            }
        }

        if (sendBusy)
        {
            SendError(ProtocolErrorCode.Busy, in header, remoteEndPoint);
            return;
        }

        oldTimer?.Dispose();
        oldReceiver?.Dispose();
        if (sessionToDisconnect is not null)
        {
            _motionSink?.OnSessionStateChanged(false);
            sessionToDisconnect.OnUserDisconnect();
        }

        SendHelloAck(sessionId, counter, selectedVersion, caps, tickHz, remoteEndPoint);
    }

    private void HandleState(in FrameHeader header, ReadOnlySpan<byte> payload, EndPoint remoteEndPoint)
    {
        if (header.SessionId == 0 ||
            (header.Flags & FrameFlags.Reliable) != 0 ||
            !FrameReader.TryReadState(payload, out StatePayload statePayload, out _))
        {
            return;
        }

        StateReceiver? receiver;
        uint activeSessionId;
        lock (_gate)
        {
            if (_disposed)
                return;

            activeSessionId = _sessionId;
            receiver = _stateReceiver;
        }

        if (receiver is null || header.SessionId != activeSessionId)
            return;

        if (!receiver.Receive(in header, in statePayload))
        {
            Interlocked.Increment(ref _intervalStaleDrops);
            return;
        }

        if (_motionSink is not null && (statePayload.MotionFlags & ProtocolConstants.MotionFlagValid) != 0)
        {
            var motionSample = MotionSample.FromStatePayload(in statePayload);
            _motionSink.OnMotionSample(in motionSample);
        }

        RecordAcceptedFrameTiming();
        if (ShouldSendStateAck(_clock.UtcNow.UtcTicks))
            SendAck(activeSessionId, header.Counter, statePayload.PhoneTimestampUs, receiver, 0, remoteEndPoint);
    }

    private void HandlePing(in FrameHeader header, ReadOnlySpan<byte> payload, EndPoint remoteEndPoint)
    {
        if (header.SessionId == 0 ||
            (header.Flags & FrameFlags.Reliable) != 0 ||
            !FrameReader.TryReadPing(payload, out PingPayload ping, out _))
        {
            return;
        }

        uint activeSessionId;
        lock (_gate)
        {
            if (_disposed)
                return;
            activeSessionId = _sessionId;
        }

        if (header.SessionId != activeSessionId)
            return;

        Span<byte> tx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.PingPayloadSize * 2];
        ulong counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
        var pongHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Pong, FrameFlags.None, activeSessionId, counter);
        var pong = new PongPayload(ping.SenderTimestampUs, (ulong)(_clock.UtcNow.UtcTicks / 10));
        if (FrameWriter.TryWritePong(tx, in pongHeader, in pong, out int written))
            _transport.Send(tx.Slice(0, written), remoteEndPoint);
    }

    private void HandleBye(in FrameHeader header, ReadOnlySpan<byte> payload, EndPoint remoteEndPoint)
    {
        if (header.SessionId == 0 ||
            !FrameReader.TryUnwrapReliable(in header, payload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out _) ||
            !FrameReader.TryReadBye(body, out ByePayload bye, out _))
        {
            return;
        }

        HostSession? session;
        StateReceiver? receiverToDispose = null;
        IDisposable? timerToDispose = null;
        uint activeSessionId;

        lock (_gate)
        {
            if (_disposed || header.SessionId != _sessionId)
                return;

            activeSessionId = _sessionId;
            session = _hostSession;
            receiverToDispose = _stateReceiver;
            _stateReceiver = null;
            timerToDispose = _linkLossTimer;
            _linkLossTimer = null;
            _generation++;
        }

        timerToDispose?.Dispose();
        _motionSink?.OnSessionStateChanged(false);
        receiverToDispose?.Dispose();

        if (hasReliable)
            SendAck(activeSessionId, header.Counter, 0, receiverToDispose, reliable.MsgId, remoteEndPoint);

        session.OnByeReceived(bye.Reason);
    }

    private void OnStateReady(long generation, HostSession session, string deviceId, in PadState state)
    {
        IDisposable? timerToCancel = null;
        SessionState current = session.State;

        if (current == SessionState.Handshaking)
        {
            session.OnHandshakeOk(deviceId);
            _motionSink?.OnSessionStateChanged(true);
        }
        else if (current == SessionState.LinkLost)
        {
            lock (_gate)
            {
                if (generation == _generation)
                {
                    timerToCancel = _linkLossTimer;
                    _linkLossTimer = null;
                }
            }

            timerToCancel?.Dispose();
            session.OnResume(deviceId);
            _motionSink?.OnSessionStateChanged(true);
        }

        session.OnFrameValid(in state);
    }

    private void OnWatchdogNeutralize(long generation, HostSession session)
    {
        IDisposable? oldTimer = null;
        lock (_gate)
        {
            if (_disposed || generation != _generation || session.State != SessionState.Active)
                return;

            oldTimer = _linkLossTimer;
            _linkLossTimer = _clock.Schedule(_linkLostGrace, () => OnLinkLossGraceElapsed(generation, session));
        }

        oldTimer?.Dispose();
        _motionSink?.OnSessionStateChanged(false);
        session.OnWatchdogTimeout();
    }

    private void OnLinkLossGraceElapsed(long generation, HostSession session)
    {
        lock (_gate)
        {
            if (_disposed || generation != _generation)
                return;

            _linkLossTimer?.Dispose();
            _linkLossTimer = null;
        }

        session.OnGraceExpired();
    }

    private void RecordAcceptedFrameTiming()
    {
        Interlocked.Increment(ref _intervalFrames);
        long nowTicks = _clock.UtcNow.UtcTicks;
        long prevTicks = Interlocked.Exchange(ref _lastFrameTicks, nowTicks);
        if (prevTicks == 0)
            return;

        long gapTicks = nowTicks - prevTicks;
        if (gapTicks <= 0)
            return;

        while (true)
        {
            long currentMax = Interlocked.Read(ref _intervalMaxGapTicks);
            if (gapTicks <= currentMax)
                break;
            if (Interlocked.CompareExchange(ref _intervalMaxGapTicks, gapTicks, currentMax) == currentMax)
                break;
        }
    }

    private void SendHelloAck(
        uint sessionId,
        ulong counter,
        byte selectedVersion,
        ProtocolCapabilities caps,
        ushort tickHz,
        EndPoint remoteEndPoint)
    {
        Span<byte> nonceBytes = stackalloc byte[Bytes16.Size];
        RandomNumberGenerator.Fill(nonceBytes);
        Bytes16.TryFrom(nonceBytes, out Bytes16 hostNonce);

        Span<byte> tx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.HelloAckPayloadSize];
        var ackHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.HelloAck, FrameFlags.None, sessionId, counter);
        var ackPayload = new HelloAckPayload(
            selectedVersion,
            ProtocolConstants.Version1,
            ProtocolConstants.Version1,
            AuthRequired: false,
            caps,
            tickHz,
            _hostId,
            hostNonce);

        if (FrameWriter.TryWriteHelloAck(tx, in ackHeader, in ackPayload, out int written))
            _transport.Send(tx.Slice(0, written), remoteEndPoint);
    }

    private bool ShouldSendStateAck(long nowTicks)
    {
        if (_ackIntervalTicks <= 0)
            return true;

        while (true)
        {
            long last = Interlocked.Read(ref _lastStateAckTicks);
            if (last != NoAckSentTicks && nowTicks - last < _ackIntervalTicks)
                return false;

            if (Interlocked.CompareExchange(ref _lastStateAckTicks, nowTicks, last) == last)
                return true;
        }
    }

    private void SendAck(
        uint sessionId,
        ulong ackCounter,
        ulong phoneTimestampUs,
        StateReceiver? receiver,
        ushort ackMsgId,
        EndPoint remoteEndPoint)
    {
        Span<byte> tx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.AckPayloadSize];
        ulong counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
        byte hostLoadPct = _hostLoadMonitor.SampleLoadPct();
        var ackHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Ack, FrameFlags.None, sessionId, counter);
        var ackPayload = new AckPayload(
            ackCounter,
            phoneTimestampUs,
            receiver?.RxReceived ?? 0,
            receiver?.RxLost ?? 0,
            receiver?.RxOutOfOrder ?? 0,
            hostLoadPct,
            0,
            ackMsgId);

        if (FrameWriter.TryWriteAck(tx, in ackHeader, in ackPayload, out int written))
        {
            _transport.Send(tx.Slice(0, written), remoteEndPoint);
            _ackSendTracker.Record(_clock.UtcNow.UtcTicks);
        }
    }

    private void SendError(ProtocolErrorCode code, in FrameHeader offendingHeader, EndPoint remoteEndPoint)
    {
        Span<byte> tx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ErrorPayloadSize];
        var errHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Error, FrameFlags.None, 0, 0);
        var errPayload = new ErrorPayload(
            code,
            (byte)offendingHeader.Type,
            offendingHeader.Version,
            ProtocolConstants.Version1,
            ProtocolConstants.Version1,
            0,
            (uint)offendingHeader.Counter);

        if (FrameWriter.TryWriteError(tx, in errHeader, in errPayload, out int written))
            _transport.Send(tx.Slice(0, written), remoteEndPoint);
    }

    private static uint NextNonZeroSessionId()
    {
        Span<byte> bytes = stackalloc byte[4];
        RandomNumberGenerator.Fill(bytes);
        uint id = BinaryPrimitives.ReadUInt32LittleEndian(bytes);
        return id == 0 ? 1u : id;
    }

    private static string FormatClientId(Bytes16 clientId)
    {
        Span<byte> bytes = stackalloc byte[Bytes16.Size];
        clientId.TryWriteTo(bytes);
        return Convert.ToHexString(bytes);
    }
}
#endif
