using System.Net;
using System.Security.Cryptography;
using System.Text;
using PhantomPad.Core.Discovery;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.PcInput;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;

namespace PhantomPad.Core.Session;

public sealed record SecureLinkHostOptions
{
    public string? HostName { get; init; }
    public ushort UdpPort { get; init; } = ProtocolConstants.DefaultUdpPort;
    public ProtocolVersionRange VersionRange { get; init; } = ProtocolVersionRange.Current;
    public StateReceiverOptions? ReceiverOptions { get; init; }
    public PadLifecycleOptions? LifecycleOptions { get; init; }
    public IHostLoadMonitor? HostLoadMonitor { get; init; }
    public TimeSpan AckInterval { get; init; } = TimeSpan.FromMilliseconds(50);
    public HandshakeRateLimiter? RateLimiter { get; init; }
    public bool DiscoveryArmed { get; init; }
    public IMotionSink? MotionSink { get; init; }
    public IPcInputSink? PcInputSink { get; init; }
    public bool PcInputEnabled { get; init; }
}

public sealed class SecureLinkHost : IDisposable
{
    private const long NoAckSentTicks = long.MinValue;

    private readonly ITransport _transport;
    private readonly ITrustedStore _trustedStore;
    private readonly IVirtualPad _pad;
    private readonly IClock _clock;
    private readonly PadLifecycle _padLifecycle;
    private readonly RumbleSender _rumbleSender;
    private readonly StateReceiverOptions _receiverOptions;
    private readonly IHostLoadMonitor _hostLoadMonitor;
    private readonly HandshakeRateLimiter _rateLimiter;
    private readonly ProtocolVersionRange _versionRange;
    private readonly DiscoveryResponder _discovery;
    private readonly IMotionSink? _motionSink;
    private readonly PcInputRouter? _pcInputRouter;
    private readonly long _ackIntervalTicks;
    private readonly TimeSpan _linkLostGrace;
    private readonly LossWindowCalculator _lossWindow = new(10);
    private readonly IntervalGapTracker _ackSendTracker = new();
    private readonly object _gate = new();

    private HostSession _hostSession;
    private SecureSession? _session;
    private StateReceiver? _stateReceiver;
    private ControlChannel? _controlChannel;
    private EndPoint? _activeEndPoint;
    private string? _activeDeviceId;
    private byte[]? _cachedMsg0Bytes;
    private byte[]? _cachedMsg1Frame;
    private int _awaitingFirstEncryptedFrame;
    private bool _pcInputEnabled;
    private long _generation;
    private uint _sessionId;
    private long _hostTxCounter;
    private long _lastStateAckTicks = NoAckSentTicks;
    private bool _disposed;

    private long _intervalFrames;
    private long _intervalStaleDrops;
    private long _intervalMaxGapTicks;
    private long _lastFrameTicks;

    public SecureLinkHost(
        ITransport transport,
        ITrustedStore trustedStore,
        IVirtualPad pad,
        IClock clock,
        SecureLinkHostOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(transport);
        ArgumentNullException.ThrowIfNull(trustedStore);
        ArgumentNullException.ThrowIfNull(pad);
        ArgumentNullException.ThrowIfNull(clock);

        options ??= new SecureLinkHostOptions();
        if (!options.VersionRange.IsValid)
            throw new ArgumentException("Invalid protocol version range.", nameof(options));
        if (options.AckInterval < TimeSpan.Zero)
            throw new ArgumentOutOfRangeException(nameof(options), options.AckInterval, "Ack interval cannot be negative.");

        _transport = transport;
        _trustedStore = trustedStore;
        _pad = pad;
        _clock = clock;
        _versionRange = options.VersionRange;
        _motionSink = options.MotionSink;
        _pcInputRouter = options.PcInputSink is not null ? new PcInputRouter(options.PcInputSink) : null;
        _pcInputEnabled = options.PcInputEnabled;
        _pcInputRouter?.SetEnabled(_pcInputEnabled);
        _receiverOptions = options.ReceiverOptions ?? new StateReceiverOptions();
        _hostLoadMonitor = options.HostLoadMonitor ?? new ProcessHostLoadMonitor(clock);
        _rateLimiter = options.RateLimiter ?? new HandshakeRateLimiter(clock);
        _discovery = new DiscoveryResponder(
            transport,
            trustedStore,
            _rateLimiter,
            options.HostName,
            options.UdpPort,
            options.VersionRange,
            armed: options.DiscoveryArmed);
        _ackIntervalTicks = options.AckInterval.Ticks;

        PadLifecycleOptions effectiveLifecycle = options.LifecycleOptions ?? new PadLifecycleOptions();
        _linkLostGrace = effectiveLifecycle.LinkLostGrace;
        _padLifecycle = new PadLifecycle(pad, clock, effectiveLifecycle with { LinkLostGrace = TimeSpan.Zero });
        _hostSession = new HostSession(_padLifecycle, _clock, _linkLostGrace);
        _rumbleSender = new RumbleSender(clock, payload => SendEncryptedRumble(in payload));
        _pad.Rumble += OnPadRumble;
    }

    public event Action<string>? DeviceConnected;
    public event Action? SessionEnded;
    public event Action<string>? VersionMismatch;

    public PadLifecycle PadLifecycle => _padLifecycle;
    public SessionState SessionState => _hostSession.State;
    public uint SessionId { get { lock (_gate) return _sessionId; } }
    public string? ActiveDeviceId { get { lock (_gate) return _activeDeviceId; } }
    public EndPoint? ActiveEndPoint { get { lock (_gate) return _activeEndPoint; } }
    public byte NegotiatedVersion { get { lock (_gate) return _session?.NegotiatedVersion ?? 0; } }
    public bool IsPlugged => _padLifecycle.IsPlugged;
    public bool DiscoveryArmed { get => _discovery.IsArmed; set => _discovery.IsArmed = value; }
    public bool PcInputEnabled { get { lock (_gate) return _pcInputEnabled; } }

    public void SetPcInputEnabled(bool enabled)
    {
        bool changed;
        SecureSession? session = null;
        uint sessionId = 0;
        EndPoint? remoteEndPoint = null;
        ControlChannel? controlChannel = null;

        lock (_gate)
        {
            changed = _pcInputEnabled != enabled;
            _pcInputEnabled = enabled;
            if (!_disposed &&
                _session is not null &&
                _session.IsEstablished &&
                _activeEndPoint is not null &&
                _controlChannel is not null)
            {
                session = _session;
                sessionId = _sessionId;
                remoteEndPoint = _activeEndPoint;
                controlChannel = _controlChannel;
            }
        }

        if (changed)
            _pcInputRouter?.SetEnabled(enabled);

        if (changed && session is not null && remoteEndPoint is not null && controlChannel is not null)
            SendEncryptedConfig(session, sessionId, controlChannel, enabled, remoteEndPoint);
    }

    public HostStatsSample TakeStatsSample()
    {
        long frames = Interlocked.Exchange(ref _intervalFrames, 0);
        long stale = Interlocked.Exchange(ref _intervalStaleDrops, 0);
        long maxGapTicks = Interlocked.Exchange(ref _intervalMaxGapTicks, 0);
        long acksSent = _ackSendTracker.TakeCountAndReset();
        double ackSendGapMaxMs = _ackSendTracker.TakeMaxGapMsAndReset();
        StateReceiver? receiver;
        lock (_gate) receiver = _stateReceiver;

        uint rxReceived = receiver?.RxReceived ?? 0;
        uint rxLost = receiver?.RxLost ?? 0;
        uint rxOutOfOrder = receiver?.RxOutOfOrder ?? 0;
        double lossPct;
        lock (_lossWindow) lossPct = _lossWindow.UpdateCumulative(rxReceived, rxLost);

        return new HostStatsSample(
            _clock.UtcNow,
            frames,
            stale,
            (double)maxGapTicks / TimeSpan.TicksPerMillisecond,
            rxReceived,
            rxLost,
            rxOutOfOrder,
            lossPct,
            _hostLoadMonitor.SampleLoadPct(),
            acksSent,
            ackSendGapMaxMs);
    }

    public void OnDatagramReceived(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint, int interfaceIndex)
    {
        if (_disposed)
            return;

        if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out ReadOnlySpan<byte> payload, out ProtocolErrorCode headerErr))
        {
            if (headerErr == ProtocolErrorCode.UnsupportedVersion)
                HandleVersionMismatch(header.Type, header.Version, header.Counter, remoteEndPoint, "header");
            return;
        }

        if ((header.Flags & FrameFlags.Encrypted) != 0)
        {
            HandleEncryptedDatagram(frame, in header, remoteEndPoint);
            return;
        }

        if (header.Type == MessageType.DiscoverReq)
        {
            HandleDiscoverReq(in header, payload, remoteEndPoint);
            return;
        }

        if (header.Type == MessageType.HsMsg &&
            header.SessionId == 0 &&
            FrameReader.TryUnwrapReliable(in header, payload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out _) &&
            hasReliable &&
            FrameReader.TryReadHsMsgSpan(body, out HsPattern pattern, out byte msgIndex, out ReadOnlySpan<byte> noiseBytes, out _) &&
            pattern == HsPattern.IK &&
            msgIndex == 0)
        {
            HandleReconnectHsMsg0(in header, in reliable, noiseBytes, remoteEndPoint);
        }
    }

    public void Dispose()
    {
        SecureSession? sessionToDispose;
        StateReceiver? receiverToDispose;
        HostSession hostSessionToDispose;

        lock (_gate)
        {
            if (_disposed) return;
            _disposed = true;
            _generation++;
            sessionToDispose = _session;
            _session = null;
            receiverToDispose = _stateReceiver;
            _stateReceiver = null;
            _controlChannel = null;
            hostSessionToDispose = _hostSession;
        }

        _pad.Rumble -= OnPadRumble;
        _rumbleSender.Stop(sendZero: false);
        _rumbleSender.Dispose();
        _pcInputRouter?.ReleaseAll();
        _motionSink?.OnSessionStateChanged(false);
        receiverToDispose?.Dispose();
        sessionToDispose?.Dispose();
        hostSessionToDispose.Dispose();
        _padLifecycle.Dispose();
    }

    private void HandleDiscoverReq(in FrameHeader header, ReadOnlySpan<byte> payload, EndPoint remoteEndPoint)
    {
        bool busy;
        lock (_gate) busy = !_disposed && _hostSession.State is SessionState.Active or SessionState.LinkLost;
        ulong counter = header.Counter;

        _discovery.HandleDiscoverReq(
            in header,
            payload,
            remoteEndPoint,
            busy,
            peerMaxVersion => HandleVersionMismatch(MessageType.DiscoverReq, peerMaxVersion, counter, remoteEndPoint, "discovery"));
    }

    private void HandleReconnectHsMsg0(
        in FrameHeader header,
        in ReliablePrefix reliable,
        ReadOnlySpan<byte> noiseBytes,
        EndPoint remoteEndPoint)
    {
        if (!_rateLimiter.AllowHandshake(remoteEndPoint))
            return;

        byte[]? cachedReply = null;
        lock (_gate)
        {
            if (_disposed) return;
            if (Volatile.Read(ref _awaitingFirstEncryptedFrame) == 1 &&
                _activeEndPoint is not null &&
                _activeEndPoint.Equals(remoteEndPoint) &&
                _cachedMsg0Bytes is not null &&
                _cachedMsg1Frame is not null &&
                noiseBytes.SequenceEqual(_cachedMsg0Bytes))
            {
                cachedReply = _cachedMsg1Frame;
            }
        }

        if (cachedReply is not null)
        {
            _transport.Send(cachedReply, remoteEndPoint);
            return;
        }

        HostIdentityKeyPair? identity = _trustedStore.GetHostIdentity();
        if (identity is null)
            return;

        TrustedDeviceRecord? matchedDevice = null;
        using KeyPair hostKp = SecureSession.CreateStaticKeyPair(identity.PrivateKey);
        SecureSession candidate = SecureSession.CreateReconnectResponder(
            hostKp,
            peerKey =>
            {
                if (_trustedStore.TryFindDeviceByPublicKey(peerKey, out TrustedDeviceRecord? rec) &&
                    rec is not null &&
                    !rec.Revoked)
                {
                    matchedDevice = rec;
                    return true;
                }
                return false;
            },
            versionRange: _versionRange);

        if (!candidate.TryReadHandshakeMessage(HsPattern.IK, 0, noiseBytes, out ProtocolErrorCode hsErr))
        {
            ProtocolVersionRange? peerVer = candidate.PeerVersionRange;
            candidate.Dispose();
            if (hsErr == ProtocolErrorCode.UnsupportedVersion && peerVer is { } pv)
            {
                string who = matchedDevice?.Name ?? "device";
                VersionMismatch?.Invoke(
                    $"Protocol version mismatch with '{who}': peer supports v{pv.MinVersion}..v{pv.MaxVersion}, host supports v{_versionRange.MinVersion}..v{_versionRange.MaxVersion}.");
                if (_rateLimiter.TryClaimVersionMismatchReply(remoteEndPoint))
                    SendError(ProtocolErrorCode.UnsupportedVersion, MessageType.HsMsg, pv.MaxVersion, header.Counter, remoteEndPoint);
            }
            return;
        }

        if (matchedDevice is null)
        {
            candidate.Dispose();
            return;
        }

        bool isBusy;
        lock (_gate)
        {
            if (_disposed) { candidate.Dispose(); return; }
            isBusy = _hostSession.State is SessionState.Active or SessionState.LinkLost &&
                     !string.Equals(_activeDeviceId, matchedDevice.DeviceId, StringComparison.Ordinal);
        }

        if (isBusy)
        {
            candidate.Dispose();
            SendError(ProtocolErrorCode.Busy, MessageType.HsMsg, candidate.NegotiatedVersion, header.Counter, remoteEndPoint);
            return;
        }

        Span<byte> msg1Buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        if (!candidate.TryWriteHandshakeFrame(new ReliablePrefix(reliable.MsgId, 0), 1, msg1Buf, out int msg1Len, out _))
        {
            candidate.Dispose();
            return;
        }

        byte[] msg1Bytes = msg1Buf[..msg1Len].ToArray();
        byte[] msg0Copy = noiseBytes.ToArray();

        HostSession? oldHostSession = null;
        HostSession hostSession;
        SecureSession? oldSession;
        StateReceiver? oldReceiver;
        bool transitionActiveToLinkLost = false;

        lock (_gate)
        {
            if (_disposed) { candidate.Dispose(); return; }

            oldSession = _session;
            oldReceiver = _stateReceiver;

            long gen = ++_generation;
            var receiver = new StateReceiver(_clock, _receiverOptions);
            var controlChannel = new ControlChannel(_clock);
            string deviceId = matchedDevice.DeviceId;
            bool sameDeviceResume = _hostSession.State is SessionState.Active or SessionState.LinkLost &&
                                    string.Equals(_activeDeviceId, deviceId, StringComparison.Ordinal);

            if (sameDeviceResume)
            {
                hostSession = _hostSession;
                transitionActiveToLinkLost = hostSession.State == SessionState.Active;
            }
            else
            {
                oldHostSession = _hostSession;
                hostSession = new HostSession(_padLifecycle, _clock, _linkLostGrace);
                hostSession.BeginHandshake();
            }

            controlChannel.SendAck += ackMsgId => OnControlSendAck(gen, candidate, ackMsgId);
            controlChannel.Delivered += msg => OnControlDelivered(gen, in msg);
            receiver.StateReady += state => OnStateReady(gen, hostSession, deviceId, in state);
            receiver.Neutralize += () => OnWatchdogNeutralize(gen, hostSession);

            _session = candidate;
            _stateReceiver = receiver;
            _controlChannel = controlChannel;
            _hostSession = hostSession;
            _sessionId = candidate.SessionId;
            _activeDeviceId = deviceId;
            _activeEndPoint = remoteEndPoint;
            _cachedMsg0Bytes = msg0Copy;
            _cachedMsg1Frame = msg1Bytes;
            Volatile.Write(ref _awaitingFirstEncryptedFrame, 1);
            _hostTxCounter = 1;
            Interlocked.Exchange(ref _lastFrameTicks, 0);
            Interlocked.Exchange(ref _lastStateAckTicks, NoAckSentTicks);
        }

        _rumbleSender.Stop(sendZero: false);
        _pcInputRouter?.ReleaseAll();
        oldReceiver?.Dispose();
        oldSession?.Dispose();
        oldHostSession?.Dispose();
        if (transitionActiveToLinkLost)
        {
            _motionSink?.OnSessionStateChanged(false);
            hostSession.OnWatchdogTimeout();
        }
        else if (oldHostSession is not null)
        {
            _motionSink?.OnSessionStateChanged(false);
        }

        _transport.Send(msg1Bytes, remoteEndPoint);
        DeviceConnected?.Invoke(matchedDevice.Name);
    }

    private void HandleEncryptedDatagram(ReadOnlySpan<byte> frame, in FrameHeader header, EndPoint remoteEndPoint)
    {
        SecureSession? session;
        StateReceiver? receiver;
        ControlChannel? controlChannel;
        HostSession hostSession;
        uint activeSid;

        lock (_gate)
        {
            if (_disposed ||
                _session is null ||
                !_session.IsEstablished ||
                header.SessionId != _session.SessionId ||
                _hostSession.State == SessionState.Ended)
            {
                return;
            }

            session = _session;
            receiver = _stateReceiver;
            controlChannel = _controlChannel;
            hostSession = _hostSession;
            activeSid = _sessionId;
        }

        Span<byte> plainBuf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        if (!session.TryDecrypt(frame, plainBuf, out int plainLen, out _))
            return;

        if (Volatile.Read(ref _awaitingFirstEncryptedFrame) == 1)
        {
            bool sendInitialConfig = false;
            bool pcInputEnabled = false;
            lock (_gate)
            {
                if (_session == session && _awaitingFirstEncryptedFrame == 1)
                {
                    _activeEndPoint = remoteEndPoint;
                    Volatile.Write(ref _awaitingFirstEncryptedFrame, 0);
                    sendInitialConfig = controlChannel is not null;
                    pcInputEnabled = _pcInputEnabled;
                }
            }

            if (sendInitialConfig && controlChannel is not null)
                SendEncryptedConfig(session, activeSid, controlChannel, pcInputEnabled, remoteEndPoint);
        }

        if (!FrameReader.TryReadHeader(plainBuf[..plainLen], out FrameHeader innerHeader, out ReadOnlySpan<byte> innerPayload, out _) ||
            !FrameReader.TryUnwrapReliable(in innerHeader, innerPayload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out _))
        {
            return;
        }

        switch (innerHeader.Type)
        {
            case MessageType.State when !hasReliable && receiver is not null && FrameReader.TryReadState(body, out StatePayload statePayload, out _):
                if (!receiver.Receive(in innerHeader, in statePayload))
                {
                    Interlocked.Increment(ref _intervalStaleDrops);
                    return;
                }

                if (_motionSink is not null)
                {
                    var motionSample = MotionSample.FromStatePayload(in statePayload);
                    _motionSink.OnMotionSample(in motionSample);
                }

                RecordAcceptedFrameTiming();
                if (ShouldSendStateAck(_clock.UtcNow.UtcTicks))
                    SendEncryptedAck(session, activeSid, innerHeader.Counter, statePayload.PhoneTimestampUs, receiver, 0, remoteEndPoint);
                break;

            case MessageType.Keyboard when hasReliable && controlChannel is not null:
                receiver?.NoteNonStateCounter(innerHeader.Counter);
                controlChannel.Receive(MessageType.Keyboard, in reliable, body);
                break;

            case MessageType.Mouse when !hasReliable && FrameReader.TryReadMouse(body, out MousePayload mouse, out _):
                receiver?.NoteNonStateCounter(innerHeader.Counter);
                bool mouseAllowed = false;
                long mouseEpoch = 0;
                lock (_gate)
                {
                    if (!_disposed &&
                        _session == session &&
                        _hostSession.State == SessionState.Active &&
                        _pcInputEnabled &&
                        _pcInputRouter is not null)
                    {
                        mouseAllowed = true;
                        mouseEpoch = _pcInputRouter.Epoch;
                    }
                }
                if (mouseAllowed)
                    _pcInputRouter?.ApplyMouse(in mouse, innerHeader.Counter, mouseEpoch);
                break;

            case MessageType.Ping when !hasReliable && FrameReader.TryReadPing(body, out PingPayload ping, out _):
                receiver?.NoteNonStateCounter(innerHeader.Counter);
                SendEncryptedPong(session, activeSid, ping.SenderTimestampUs, remoteEndPoint);
                break;

            case MessageType.Bye when FrameReader.TryReadBye(body, out ByePayload bye, out _):
                EndSessionOnBye(session, hostSession, hasReliable ? reliable.MsgId : (ushort)0, bye.Reason, remoteEndPoint);
                break;
        }
    }

    private void EndSessionOnBye(SecureSession session, HostSession hostSession, ushort ackMsgId, ByeReason reason, EndPoint remoteEndPoint)
    {
        if (ackMsgId != 0)
            SendEncryptedAck(session, session.SessionId, 0, 0, null, ackMsgId, remoteEndPoint);

        StateReceiver? receiverToDispose = null;
        SecureSession? sessionToDispose = null;

        lock (_gate)
        {
            if (_disposed || _session != session)
                return;

            _generation++;
            sessionToDispose = _session;
            _session = null;
            _sessionId = 0;
            _activeDeviceId = null;
            _activeEndPoint = null;
            _cachedMsg0Bytes = null;
            _cachedMsg1Frame = null;
            Volatile.Write(ref _awaitingFirstEncryptedFrame, 0);
            receiverToDispose = _stateReceiver;
            _stateReceiver = null;
            _controlChannel = null;
        }

        _rumbleSender.Stop(sendZero: false);
        _pcInputRouter?.ReleaseAll();
        _motionSink?.OnSessionStateChanged(false);
        receiverToDispose?.Dispose();
        sessionToDispose?.Dispose();
        hostSession.OnByeReceived(reason);
        SessionEnded?.Invoke();
    }

    private void OnStateReady(long generation, HostSession session, string deviceId, in PadState state)
    {
        SessionState current = session.State;

        if (current == SessionState.Handshaking)
        {
            session.OnHandshakeOk(deviceId);
            _motionSink?.OnSessionStateChanged(true);
        }
        else if (current == SessionState.LinkLost)
        {
            session.OnResume(deviceId);
            _motionSink?.OnSessionStateChanged(true);
        }

        session.OnFrameValid(in state);
    }

    private void OnWatchdogNeutralize(long generation, HostSession session)
    {
        lock (_gate)
        {
            if (_disposed || generation != _generation || session.State != SessionState.Active)
                return;
        }

        _rumbleSender.Stop(sendZero: false);
        _pcInputRouter?.ReleaseAll();
        _motionSink?.OnSessionStateChanged(false);
        session.OnWatchdogTimeout();
    }

    private void OnControlSendAck(long generation, SecureSession session, ushort ackMsgId)
    {
        EndPoint? remoteEndPoint;
        uint sessionId;
        lock (_gate)
        {
            if (_disposed || generation != _generation || _session != session || _activeEndPoint is null)
                return;
            remoteEndPoint = _activeEndPoint;
            sessionId = _sessionId;
        }

        SendEncryptedAck(session, sessionId, 0, 0, null, ackMsgId, remoteEndPoint);
    }

    private void OnControlDelivered(long generation, in ControlMessage message)
    {
        if (message.Type != MessageType.Keyboard)
            return;

        bool allowed = false;
        long keyboardEpoch = 0;
        lock (_gate)
        {
            if (!_disposed &&
                generation == _generation &&
                _hostSession.State == SessionState.Active &&
                _pcInputEnabled &&
                _pcInputRouter is not null)
            {
                allowed = true;
                keyboardEpoch = _pcInputRouter.Epoch;
            }
        }

        if (!allowed)
            return;

        if (FrameReader.TryReadKeyboard(message.Body.Span, out KeyboardPayload keyboard, out _))
            _pcInputRouter?.ApplyKeyboard(in keyboard, keyboardEpoch);
    }

    private void SendEncryptedConfig(
        SecureSession session,
        uint sessionId,
        ControlChannel controlChannel,
        bool pcInputEnabled,
        EndPoint remoteEndPoint)
    {
        ConfigFeatures features = ConfigFeatures.Rumble;
        if (_motionSink is not null)
            features |= ConfigFeatures.Motion;
        if (pcInputEnabled)
            features |= ConfigFeatures.PcInput;

        var config = new ConfigPayload(
            PhantomPadDefaults.SendCapHz,
            (ushort)Math.Clamp(PhantomPadDefaults.IdleGrace.TotalSeconds, 0, ushort.MaxValue),
            features);

        Span<byte> body = stackalloc byte[ProtocolConstants.ConfigBodySize];
        Span<byte> tempFrame = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize + ProtocolConstants.ConfigBodySize];
        var tempHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Config, FrameFlags.Reliable, sessionId, 0);
        if (!FrameWriter.TryWriteConfig(tempFrame, in tempHeader, new ReliablePrefix(1, 0), in config, out _))
            return;
        tempFrame.Slice(ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize, ProtocolConstants.ConfigBodySize).CopyTo(body);

        if (!controlChannel.TrySend(MessageType.Config, body, out ushort msgId))
            return;

        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize + ProtocolConstants.ConfigBodySize];
        Span<byte> enc = stackalloc byte[plain.Length + ProtocolConstants.AeadTagSize];
        ulong counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Config, FrameFlags.Reliable, sessionId, counter);
        if (FrameWriter.TryWriteConfig(plain, in hdr, new ReliablePrefix(msgId, 0), in config, out int plainLen) &&
            session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
        {
            _transport.Send(enc[..encLen], remoteEndPoint);
        }
    }

    private void OnPadRumble(byte largeMotor, byte smallMotor)
    {
        lock (_gate)
        {
            if (_disposed ||
                _session is null ||
                !_session.IsEstablished ||
                _hostSession.State != SessionState.Active ||
                _activeEndPoint is null)
            {
                return;
            }
        }

        _rumbleSender.Update(largeMotor, smallMotor);
    }

    public bool TrySendRumblePulse(byte largeMotor, byte smallMotor, ushort durationMs = 200)
    {
        lock (_gate)
        {
            if (_disposed ||
                _session is null ||
                !_session.IsEstablished ||
                _hostSession.State != SessionState.Active ||
                _activeEndPoint is null)
            {
                return false;
            }
        }

        var payload = new RumblePayload(
            RumbleSender.ScaleMotorByteToUShort(largeMotor),
            RumbleSender.ScaleMotorByteToUShort(smallMotor),
            durationMs);
        SendEncryptedRumble(in payload);
        return true;
    }

    private void SendEncryptedRumble(in RumblePayload payload)
    {
        SecureSession? session;
        uint sessionId;
        EndPoint? remoteEndPoint;

        lock (_gate)
        {
            if (_disposed ||
                _session is null ||
                !_session.IsEstablished ||
                _hostSession.State != SessionState.Active ||
                _activeEndPoint is null)
            {
                return;
            }

            session = _session;
            sessionId = _sessionId;
            remoteEndPoint = _activeEndPoint;
        }

        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.RumblePayloadSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.RumblePayloadSize + ProtocolConstants.AeadTagSize];
        ulong counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Rumble, FrameFlags.None, sessionId, counter);

        if (FrameWriter.TryWriteRumble(plain, in hdr, in payload, out int plainLen) &&
            session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
        {
            _transport.Send(enc[..encLen], remoteEndPoint);
        }
    }

    private void HandleVersionMismatch(MessageType offendingType, byte offendingVersion, ulong counter, EndPoint remoteEndPoint, string source)
    {
        if (!_rateLimiter.TryClaimVersionMismatchReply(remoteEndPoint))
            return;

        VersionMismatch?.Invoke(
            $"Protocol version mismatch in {source}: peer sent v{offendingVersion}, host supports v{_versionRange.MinVersion}..v{_versionRange.MaxVersion}.");
        SendError(ProtocolErrorCode.UnsupportedVersion, offendingType, offendingVersion, counter, remoteEndPoint);
    }

    private void SendEncryptedAck(
        SecureSession session,
        uint sessionId,
        ulong ackCounter,
        ulong phoneTimestampUs,
        StateReceiver? receiver,
        ushort ackMsgId,
        EndPoint remoteEndPoint)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.AckPayloadSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.AckPayloadSize + ProtocolConstants.AeadTagSize];
        ulong counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Ack, FrameFlags.None, sessionId, counter);
        var ack = new AckPayload(
            ackCounter,
            phoneTimestampUs,
            receiver?.RxReceived ?? 0,
            receiver?.RxLost ?? 0,
            receiver?.RxOutOfOrder ?? 0,
            _hostLoadMonitor.SampleLoadPct(),
            0,
            ackMsgId);

        if (FrameWriter.TryWriteAck(plain, in hdr, in ack, out int plainLen) &&
            session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
        {
            _transport.Send(enc[..encLen], remoteEndPoint);
            _ackSendTracker.Record(_clock.UtcNow.UtcTicks);
        }
    }

    private void SendEncryptedPong(SecureSession session, uint sessionId, ulong senderTsUs, EndPoint remoteEndPoint)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.PongPayloadSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.PongPayloadSize + ProtocolConstants.AeadTagSize];
        ulong counter = (ulong)Interlocked.Increment(ref _hostTxCounter);
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Pong, FrameFlags.None, sessionId, counter);
        var pong = new PongPayload(senderTsUs, (ulong)(_clock.UtcNow.UtcTicks / 10));

        if (FrameWriter.TryWritePong(plain, in hdr, in pong, out int plainLen) &&
            session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
        {
            _transport.Send(enc[..encLen], remoteEndPoint);
        }
    }

    private void SendError(ProtocolErrorCode code, MessageType offendingType, byte offendingVersion, ulong counter, EndPoint remoteEndPoint)
    {
        Span<byte> tx = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ErrorPayloadSize];
        var errHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Error, FrameFlags.None, 0, 0);
        var errPayload = new ErrorPayload(
            code,
            (byte)offendingType,
            offendingVersion,
            _versionRange.MinVersion,
            _versionRange.MaxVersion,
            0,
            (uint)counter);

        if (FrameWriter.TryWriteError(tx, in errHeader, in errPayload, out int written))
            _transport.Send(tx[..written], remoteEndPoint);
    }

    private void RecordAcceptedFrameTiming()
    {
        Interlocked.Increment(ref _intervalFrames);
        long nowTicks = _clock.UtcNow.UtcTicks;
        long prevTicks = Interlocked.Exchange(ref _lastFrameTicks, nowTicks);
        if (prevTicks == 0) return;
        long gapTicks = nowTicks - prevTicks;
        if (gapTicks <= 0) return;

        while (true)
        {
            long currentMax = Interlocked.Read(ref _intervalMaxGapTicks);
            if (gapTicks <= currentMax) break;
            if (Interlocked.CompareExchange(ref _intervalMaxGapTicks, gapTicks, currentMax) == currentMax) break;
        }
    }

    private bool ShouldSendStateAck(long nowTicks)
    {
        if (_ackIntervalTicks <= 0) return true;
        while (true)
        {
            long last = Interlocked.Read(ref _lastStateAckTicks);
            if (last != NoAckSentTicks && nowTicks - last < _ackIntervalTicks) return false;
            if (Interlocked.CompareExchange(ref _lastStateAckTicks, nowTicks, last) == last) return true;
        }
    }
}
