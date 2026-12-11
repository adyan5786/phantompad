using System.Buffers.Binary;
using System.Net;
using System.Security.Cryptography;
using PhantomPad.Core.Discovery;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;

namespace PhantomPad.Core.Session;

public sealed class PairingHost : IDisposable
{
    private static readonly TimeSpan RetryInterval = TimeSpan.FromMilliseconds(250);
    private const int MaxReliableRetries = 12;

    private enum RequestStage
    {
        None = 0,
        AwaitingMsg2 = 1,
        AwaitingHelloName = 2,
        AwaitingDecision = 3,
    }

    private readonly ITransport _transport;
    private readonly ITrustedStore _trustedStore;
    private readonly PairingWindow _window;
    private readonly IClock _clock;
    private readonly HandshakeRateLimiter _rateLimiter;
    private readonly DiscoveryResponder _discovery;
    private readonly string _hostName;
    private readonly object _gate = new();

    private RequestStage _stage;
    private EndPoint? _activeEndPoint;
    private SecureSession? _session;
    private byte[]? _cachedMsg0Bytes;
    private byte[]? _cachedMsg1Frame;
    private byte[]? _cachedMsg2AckFrame;
    private byte[]? _peerPublicKey;
    private string? _code6;
    private string? _deviceName;
    private bool _hostConfirmed;
    private bool _phoneConfirmed;
    private bool _completed;
    private ulong _txCounter;
    private ushort _nextMsgId = 1;
    private readonly HashSet<ushort> _seenRxMsgIds = new();
    private readonly Dictionary<ushort, PendingReliable> _pendingSends = new();
    private bool _disposed;

    public PairingHost(
        ITransport transport,
        ITrustedStore trustedStore,
        PairingWindow window,
        IClock clock,
        string? hostName = null,
        HandshakeRateLimiter? rateLimiter = null)
    {
        ArgumentNullException.ThrowIfNull(transport);
        ArgumentNullException.ThrowIfNull(trustedStore);
        ArgumentNullException.ThrowIfNull(window);
        ArgumentNullException.ThrowIfNull(clock);

        _transport = transport;
        _trustedStore = trustedStore;
        _window = window;
        _clock = clock;
        _rateLimiter = rateLimiter ?? new HandshakeRateLimiter(clock);
        _hostName = string.IsNullOrWhiteSpace(hostName) ? Environment.MachineName : hostName.Trim();
        ushort udpPort = transport.LocalEndPoint is IPEndPoint ep && ep.Port > 0
            ? (ushort)ep.Port
            : ProtocolConstants.DefaultUdpPort;
        _discovery = new DiscoveryResponder(transport, trustedStore, _rateLimiter, _hostName, udpPort, armed: false);

        _window.RequestConfirmed += OnWindowConfirmed;
        _window.RequestDeclined += OnWindowDeclined;
        _window.RequestTimedOut += OnWindowTimedOut;
        _window.RequestAborted += OnWindowAborted;
    }

    public event Action<TrustedDeviceRecord>? PairingSucceeded;

    public event Action<string>? PairingFailed;

    public void OnDatagramReceived(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint, int interfaceIndex)
    {
        if (_disposed)
            return;

        if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out ReadOnlySpan<byte> payload, out _))
            return;

        if ((header.Flags & FrameFlags.Encrypted) != 0)
        {
            HandleEncryptedDatagram(frame, in header, remoteEndPoint);
            return;
        }

        if (header.Type == MessageType.DiscoverReq)
        {
            bool busy;
            lock (_gate) busy = _window.HasActiveRequest || _stage != RequestStage.None;
            _discovery.IsArmed = _window.IsOpen;
            _discovery.HandleDiscoverReq(in header, payload, remoteEndPoint, busy);
            return;
        }

        if (header.Type == MessageType.HsMsg &&
            header.SessionId == 0 &&
            FrameReader.TryUnwrapReliable(in header, payload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out _) &&
            hasReliable &&
            FrameReader.TryReadHsMsgSpan(body, out HsPattern pattern, out byte msgIndex, out ReadOnlySpan<byte> noiseBytes, out _))
        {
            HandleHsMsg(in header, reliable, pattern, msgIndex, noiseBytes, remoteEndPoint);
        }
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed)
                return;
            _disposed = true;
        }

        _window.RequestConfirmed -= OnWindowConfirmed;
        _window.RequestDeclined -= OnWindowDeclined;
        _window.RequestTimedOut -= OnWindowTimedOut;
        _window.RequestAborted -= OnWindowAborted;

        ResetActiveSession();
    }

    private void HandleHsMsg(
        in FrameHeader header,
        in ReliablePrefix reliable,
        HsPattern pattern,
        byte msgIndex,
        ReadOnlySpan<byte> noiseBytes,
        EndPoint remoteEndPoint)
    {
        if (pattern != HsPattern.XX)
        {
            SendError(ProtocolErrorCode.MalformedFrame, in header, remoteEndPoint);
            return;
        }

        if (msgIndex == 0)
        {
            HandleHsMsg0(in header, noiseBytes, remoteEndPoint);
        }
        else if (msgIndex == 2)
        {
            HandleHsMsg2(in header, reliable, noiseBytes, remoteEndPoint);
        }
    }

    private void HandleHsMsg0(in FrameHeader header, ReadOnlySpan<byte> noiseBytes, EndPoint remoteEndPoint)
    {
        if (!_rateLimiter.AllowHandshake(remoteEndPoint))
            return;

        byte[]? msg1ToResend = null;
        bool rejectClosed = false;
        bool rejectBusy = false;

        lock (_gate)
        {
            if (_disposed)
                return;

            if (_stage == RequestStage.AwaitingMsg2 &&
                _activeEndPoint is not null &&
                _activeEndPoint.Equals(remoteEndPoint) &&
                _cachedMsg0Bytes is not null &&
                noiseBytes.SequenceEqual(_cachedMsg0Bytes))
            {
                msg1ToResend = _cachedMsg1Frame;
            }
            else if (!_window.IsOpen)
            {
                rejectClosed = true;
            }
            else if (_window.HasActiveRequest || _stage != RequestStage.None)
            {
                rejectBusy = true;
            }
            else if (!_window.TryBeginRequest())
            {
                rejectBusy = true;
            }
            else
            {
                HostIdentityKeyPair identity = _trustedStore.GetOrCreateHostIdentity();
                using KeyPair hostKp = SecureSession.CreateStaticKeyPair(identity.PrivateKey);
                SecureSession session = SecureSession.CreatePairingResponder(hostKp);

                if (!session.TryReadHandshakeMessage(HsPattern.XX, 0, noiseBytes, out _))
                {
                    session.Dispose();
                    _window.FailActiveRequest();
                    SendError(ProtocolErrorCode.AuthFailed, in header, remoteEndPoint);
                    return;
                }

                Span<byte> msg1Buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
                if (!session.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), NextTxCounterLocked(), msg1Buf, out int msg1Len, out _))
                {
                    session.Dispose();
                    _window.FailActiveRequest();
                    SendError(ProtocolErrorCode.Internal, in header, remoteEndPoint);
                    return;
                }

                _stage = RequestStage.AwaitingMsg2;
                _activeEndPoint = remoteEndPoint;
                _session = session;
                _cachedMsg0Bytes = noiseBytes.ToArray();
                _cachedMsg1Frame = msg1Buf[..msg1Len].ToArray();
                _cachedMsg2AckFrame = null;
                _peerPublicKey = null;
                _code6 = null;
                _deviceName = null;
                _hostConfirmed = false;
                _phoneConfirmed = false;
                _completed = false;
                _nextMsgId = 1;
                _seenRxMsgIds.Clear();
                ClearPendingSendsLocked();
                msg1ToResend = _cachedMsg1Frame;
            }
        }

        if (rejectClosed)
        {
            SendError(ProtocolErrorCode.InvalidSession, in header, remoteEndPoint);
            return;
        }

        if (rejectBusy)
        {
            SendError(ProtocolErrorCode.Busy, in header, remoteEndPoint);
            return;
        }

        if (msg1ToResend is not null)
            _transport.Send(msg1ToResend, remoteEndPoint);
    }

    private void HandleHsMsg2(
        in FrameHeader header,
        in ReliablePrefix reliable,
        ReadOnlySpan<byte> noiseBytes,
        EndPoint remoteEndPoint)
    {
        byte[]? cachedAck = null;
        byte[]? helloFrame = null;
        bool failAttempt = false;

        lock (_gate)
        {
            if (_disposed || _session is null || _activeEndPoint is null || !_activeEndPoint.Equals(remoteEndPoint))
                return;

            if (_stage != RequestStage.AwaitingMsg2)
            {
                if (_session.IsEstablished && _cachedMsg2AckFrame is not null)
                    cachedAck = _cachedMsg2AckFrame;
            }
            else
            {
                if (!_session.TryReadHandshakeMessage(HsPattern.XX, 2, noiseBytes, out _))
                {
                    ClearActiveLocked(out var oldSession, out var oldPending);
                    oldSession?.Dispose();
                    DisposePending(oldPending);
                    failAttempt = true;
                }
                else
                {
                    _code6 = _session.ComparisonCode;
                    _peerPublicKey = _session.RemoteStaticPublicKey.ToArray();
                    _stage = RequestStage.AwaitingHelloName;

                    _cachedMsg2AckFrame = BuildEncryptedAckLocked(_session, reliable.MsgId);
                    cachedAck = _cachedMsg2AckFrame;

                    Span<byte> opBuf = stackalloc byte[PairingCodec.MaxEncodedBytes];
                    if (PairingCodec.TryEncodeHelloName(_hostName, opBuf, out int opLen))
                        helloFrame = QueueReliableLayoutLocked(opBuf[..opLen], remoteEndPoint);
                }
            }
        }

        if (failAttempt)
        {
            SendError(ProtocolErrorCode.AuthFailed, in header, remoteEndPoint);
            _window.FailActiveRequest();
            PairingFailed?.Invoke("Pairing handshake failed.");
            return;
        }

        if (cachedAck is not null)
            _transport.Send(cachedAck, remoteEndPoint);
        if (helloFrame is not null)
            _transport.Send(helloFrame, remoteEndPoint);
    }

    private void HandleEncryptedDatagram(ReadOnlySpan<byte> frame, in FrameHeader header, EndPoint remoteEndPoint)
    {
        Span<byte> plainBuf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        int plainLen;
        EndPoint? activeEp;
        ushort ackToSendMsgId = 0;
        byte[]? ackFrame = null;
        string? presentName = null;
        string? presentCode6 = null;
        bool declinedByPeer = false;
        TrustedDeviceRecord? committedRecord = null;
        byte[]? commitFrame = null;

        lock (_gate)
        {
            if (_disposed || _session is null || !_session.IsEstablished || _activeEndPoint is null)
                return;

            if (!_activeEndPoint.Equals(remoteEndPoint) || header.SessionId != _session.SessionId)
                return;

            if (!_session.TryDecrypt(frame, plainBuf, out plainLen, out _))
                return;

            if (!FrameReader.TryReadHeader(plainBuf[..plainLen], out FrameHeader innerHeader, out ReadOnlySpan<byte> innerPayload, out _) ||
                !FrameReader.TryUnwrapReliable(in innerHeader, innerPayload, out bool hasReliable, out ReliablePrefix reliable, out ReadOnlySpan<byte> body, out _))
            {
                return;
            }

            activeEp = _activeEndPoint;

            if (innerHeader.Type == MessageType.Ack)
            {
                if (FrameReader.TryReadAck(body, out AckPayload ack, out _) && ack.AckMsgId != 0)
                    AckPendingSendLocked(ack.AckMsgId);
                return;
            }

            if (hasReliable)
            {
                ackToSendMsgId = reliable.MsgId;
                bool duplicate = !_seenRxMsgIds.Add(reliable.MsgId);
                ackFrame = BuildEncryptedAckLocked(_session, reliable.MsgId);
                if (duplicate)
                    goto SendAckOnly;
            }

            if (innerHeader.Type == MessageType.Bye)
            {
                if (FrameReader.TryReadBye(body, out _, out _))
                {
                    ClearActiveLocked(out var oldSession, out var oldPending);
                    oldSession?.Dispose();
                    DisposePending(oldPending);
                    declinedByPeer = true;
                }
            }
            else if (innerHeader.Type == MessageType.Layout)
            {
                if (FrameReader.TryReadLayout(body, out LayoutPayload layout, out _) &&
                    PairingCodec.TryDecode(in layout, out PairingOp op, out string name))
                {
                    if (op == PairingOp.HelloName && _stage == RequestStage.AwaitingHelloName)
                    {
                        _deviceName = string.IsNullOrWhiteSpace(name) ? "Phone" : name;
                        _stage = RequestStage.AwaitingDecision;
                        presentName = _deviceName;
                        presentCode6 = _code6;
                    }
                    else if (op == PairingOp.Confirm && _stage is RequestStage.AwaitingHelloName or RequestStage.AwaitingDecision)
                    {
                        if (_completed)
                        {
                            Span<byte> commitOp = stackalloc byte[1];
                            if (PairingCodec.TryEncodeOp(PairingOp.Commit, commitOp, out int commitLen))
                                commitFrame = BuildEncryptedLayoutFrameLocked(_session, NextMsgIdLocked(), attempt: 0, commitOp[..commitLen]);
                        }
                        else
                        {
                            _phoneConfirmed = true;
                            committedRecord = TryCompleteLocked(activeEp, out commitFrame);
                        }
                    }
                }
            }
        }

    SendAckOnly:
        if (ackFrame is not null && ackToSendMsgId != 0)
            _transport.Send(ackFrame, remoteEndPoint);

        if (declinedByPeer)
        {
            _window.FailActiveRequest();
            PairingFailed?.Invoke("Pairing cancelled by phone.");
            return;
        }

        if (presentName is not null && presentCode6 is not null)
            _window.PresentRequest(presentName, presentCode6);

        if (commitFrame is not null)
            _transport.Send(commitFrame, remoteEndPoint);

        if (committedRecord is not null)
        {
            _window.CompleteActiveRequest();
            PairingSucceeded?.Invoke(committedRecord);
        }
    }

    private void OnWindowConfirmed()
    {
        EndPoint? ep;
        byte[]? confirmFrame = null;
        byte[]? commitFrame = null;
        TrustedDeviceRecord? committedRecord;

        lock (_gate)
        {
            if (_disposed || _session is null || !_session.IsEstablished || _activeEndPoint is null)
                return;

            _hostConfirmed = true;
            ep = _activeEndPoint;

            Span<byte> opBuf = stackalloc byte[1];
            if (PairingCodec.TryEncodeOp(PairingOp.Confirm, opBuf, out int opLen))
                confirmFrame = QueueReliableLayoutLocked(opBuf[..opLen], ep);

            committedRecord = TryCompleteLocked(ep, out commitFrame);
        }

        if (ep is not null)
        {
            if (confirmFrame is not null)
                _transport.Send(confirmFrame, ep);
            if (commitFrame is not null)
                _transport.Send(commitFrame, ep);
        }

        if (committedRecord is not null)
        {
            _window.CompleteActiveRequest();
            PairingSucceeded?.Invoke(committedRecord);
        }
    }

    private void OnWindowDeclined()
    {
        SendTerminalAndClear(ProtocolErrorCode.AuthFailed, ByeReason.User, "Pairing declined by host.");
    }

    private void OnWindowTimedOut()
    {
        SendTerminalAndClear(ProtocolErrorCode.Timeout, ByeReason.Error, "Pairing timed out.");
    }

    private void OnWindowAborted()
    {
        SendTerminalAndClear(ProtocolErrorCode.InvalidSession, ByeReason.User, "Pairing closed.");
    }

    private void SendTerminalAndClear(ProtocolErrorCode errorCode, ByeReason byeReason, string reasonMessage)
    {
        EndPoint? ep = null;
        byte[]? byeOrErrFrame = null;
        SecureSession? oldSession;
        List<PendingReliable>? oldPending;

        lock (_gate)
        {
            ep = _activeEndPoint;
            if (ep is not null)
            {
                if (_session is not null && _session.IsEstablished)
                {
                    byeOrErrFrame = BuildEncryptedByeLocked(_session, byeReason, errorCode);
                }
                else
                {
                    byeOrErrFrame = BuildErrorFrame(errorCode, MessageType.HsMsg);
                }
            }

            ClearActiveLocked(out oldSession, out oldPending);
        }

        DisposePending(oldPending);
        if (ep is not null && byeOrErrFrame is not null)
            _transport.Send(byeOrErrFrame, ep);

        oldSession?.Dispose();
        PairingFailed?.Invoke(reasonMessage);
    }

    private TrustedDeviceRecord? TryCompleteLocked(EndPoint remoteEndPoint, out byte[]? commitFrame)
    {
        commitFrame = null;
        if (_completed || !_hostConfirmed || !_phoneConfirmed || _session is null || !_session.IsEstablished || _peerPublicKey is null)
            return null;

        _completed = true;
        string deviceId = Convert.ToHexString(_peerPublicKey);
        string name = string.IsNullOrWhiteSpace(_deviceName) ? "Phone" : _deviceName;
        DateTimeOffset now = _clock.UtcNow;
        var record = new TrustedDeviceRecord(deviceId, name, _peerPublicKey, now, now);
        _trustedStore.SaveDevice(record);

        Span<byte> opBuf = stackalloc byte[1];
        if (PairingCodec.TryEncodeOp(PairingOp.Commit, opBuf, out int opLen))
            commitFrame = BuildEncryptedLayoutFrameLocked(_session, NextMsgIdLocked(), attempt: 0, opBuf[..opLen]);

        ClearPendingSendsLocked();
        return record;
    }

    private byte[]? QueueReliableLayoutLocked(ReadOnlySpan<byte> chunkData, EndPoint remoteEndPoint)
    {
        if (_session is null || !_session.IsEstablished)
            return null;

        ushort msgId = NextMsgIdLocked();
        byte[] copy = chunkData.ToArray();
        byte[]? initialFrame = BuildEncryptedLayoutFrameLocked(_session, msgId, attempt: 0, copy);
        if (initialFrame is null)
            return null;

        var pending = new PendingReliable(msgId, copy, remoteEndPoint);
        pending.Timer = _clock.Schedule(RetryInterval, () => OnRetryTick(msgId));
        _pendingSends[msgId] = pending;
        return initialFrame;
    }

    private void OnRetryTick(ushort msgId)
    {
        byte[]? frame = null;
        EndPoint? ep = null;

        lock (_gate)
        {
            if (_disposed || _session is null || !_session.IsEstablished || !_pendingSends.TryGetValue(msgId, out PendingReliable? pending))
                return;

            if (pending.Attempt >= MaxReliableRetries)
            {
                _pendingSends.Remove(msgId);
                pending.Timer?.Dispose();
                return;
            }

            pending.Attempt++;
            frame = BuildEncryptedLayoutFrameLocked(_session, msgId, pending.Attempt, pending.ChunkData);
            if (frame is not null)
            {
                ep = pending.RemoteEndPoint;
                pending.Timer = _clock.Schedule(RetryInterval, () => OnRetryTick(msgId));
            }
        }

        if (frame is not null && ep is not null)
            _transport.Send(frame, ep);
    }

    private byte[]? BuildEncryptedLayoutFrameLocked(SecureSession session, ushort msgId, byte attempt, ReadOnlySpan<byte> chunkData)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Layout, FrameFlags.Reliable, session.SessionId, 0);
        var rel = new ReliablePrefix(msgId, attempt, 0);
        var payload = new LayoutPayload(PairingCodec.PairingLayoutHash, 0, 1, chunkData.ToArray());

        if (!FrameWriter.TryWriteLayout(plain, in header, in rel, in payload, out int plainLen))
            return null;

        if (!session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
            return null;

        return enc[..encLen].ToArray();
    }

    private byte[]? BuildEncryptedAckLocked(SecureSession session, ushort ackMsgId)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Ack, FrameFlags.None, session.SessionId, 0);
        var payload = new AckPayload(0, 0, 0, 0, 0, 0, 0, ackMsgId);

        if (!FrameWriter.TryWriteAck(plain, in header, in payload, out int plainLen))
            return null;

        if (!session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
            return null;

        return enc[..encLen].ToArray();
    }

    private byte[]? BuildEncryptedByeLocked(SecureSession session, ByeReason reason, ProtocolErrorCode code)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        ushort msgId = NextMsgIdLocked();
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, session.SessionId, 0);
        var rel = new ReliablePrefix(msgId, 0, 0);
        var payload = new ByePayload(reason, code);

        if (!FrameWriter.TryWriteBye(plain, in header, in payload, rel, out int plainLen))
            return null;

        if (!session.Encrypt(plain[..plainLen], enc, out int encLen, out _))
            return null;

        return enc[..encLen].ToArray();
    }

    private static byte[]? BuildErrorFrame(ProtocolErrorCode code, MessageType offendingType)
    {
        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ErrorPayloadSize];
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.Error, FrameFlags.None, 0, 0);
        var payload = new ErrorPayload(code, (byte)offendingType, ProtocolConstants.Version1, ProtocolConstants.Version1, ProtocolConstants.Version1, 0, 0);
        return FrameWriter.TryWriteError(buf, in header, in payload, out int written) ? buf[..written].ToArray() : null;
    }

    private void SendError(ProtocolErrorCode code, in FrameHeader offendingHeader, EndPoint remoteEndPoint)
    {
        byte[]? buf = BuildErrorFrame(code, offendingHeader.Type);
        if (buf is not null)
            _transport.Send(buf, remoteEndPoint);
    }

    private ulong NextTxCounterLocked()
    {
        _txCounter++;
        return _txCounter;
    }

    private ushort NextMsgIdLocked()
    {
        ushort id = _nextMsgId == 0 ? (ushort)1 : _nextMsgId;
        _nextMsgId = id == ushort.MaxValue ? (ushort)1 : (ushort)(id + 1);
        return id;
    }

    private void AckPendingSendLocked(ushort msgId)
    {
        if (_pendingSends.Remove(msgId, out PendingReliable? pending))
            pending.Timer?.Dispose();
    }

    private void ClearPendingSendsLocked()
    {
        foreach (PendingReliable pending in _pendingSends.Values)
            pending.Timer?.Dispose();
        _pendingSends.Clear();
    }

    private void ClearActiveLocked(out SecureSession? session, out List<PendingReliable>? pending)
    {
        _stage = RequestStage.None;
        _activeEndPoint = null;
        session = _session;
        _session = null;
        _cachedMsg0Bytes = null;
        _cachedMsg1Frame = null;
        _cachedMsg2AckFrame = null;
        _peerPublicKey = null;
        _code6 = null;
        _deviceName = null;
        _hostConfirmed = false;
        _phoneConfirmed = false;
        _completed = false;
        _seenRxMsgIds.Clear();
        pending = _pendingSends.Count > 0 ? new List<PendingReliable>(_pendingSends.Values) : null;
        _pendingSends.Clear();
    }

    private static void DisposePending(List<PendingReliable>? pending)
    {
        if (pending is null)
            return;
        for (int i = 0; i < pending.Count; i++)
            pending[i].Timer?.Dispose();
    }

    private void ResetActiveSession()
    {
        SecureSession? session;
        List<PendingReliable>? pending;
        lock (_gate)
        {
            ClearActiveLocked(out session, out pending);
        }

        DisposePending(pending);
        session?.Dispose();
    }

    private sealed class PendingReliable(ushort msgId, byte[] chunkData, EndPoint remoteEndPoint)
    {
        public ushort MsgId { get; } = msgId;
        public byte[] ChunkData { get; } = chunkData;
        public EndPoint RemoteEndPoint { get; } = remoteEndPoint;
        public byte Attempt { get; set; }
        public IDisposable? Timer { get; set; }
    }
}
