using System.Net;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using Torann;

namespace PhantomPad.Tools.FakePhone;

public sealed class SecureFakePhoneClient : IAsyncDisposable
{
    private const int RttRingCapacity = 65536;
    private static readonly int[] ReconnectBackoffMs = [0, 100, 250, 500, 1000];
    private static readonly long AckTimeoutTicks = TimeSpan.FromMilliseconds(1500).Ticks;
    private static readonly long HandshakeRetryTicks = TimeSpan.FromMilliseconds(400).Ticks;

    private readonly KeyPair _phoneKeyPair;
    private readonly byte[] _hostPublicKey;
    private readonly IClock _clock;
    private readonly object _gate = new();
    private readonly double[] _rttRing = new double[RttRingCapacity];

    private UdpTransport _transport;
    private Task _rxTask = Task.CompletedTask;
    private CancellationTokenSource? _rxCts;
    private CancellationTokenSource? _runCts;
    private Task? _txTask;

    private IPEndPoint _targetEndPoint;
    private SecureSession? _session;
    private byte[]? _pendingMsg0;
    private long _lastHsSentTicks;
    private long _lastAckTicks;
    private long _disconnectStartTicks;
    private long _lastReconnectDurationMs;
    private int _reconnectAttempt;
    private long _nextReconnectTicks;
    private ulong _txCounter = 1;
    private ushort _msgId = 1;

    private int _scenario = (int)FakePhoneScenario.Idle;
    private int _rateHz = 30;
    private long _modeStartTicks;
    private int _stepIndex;
    private PadState _lastSentState = PadState.Neutral;

    private int _rttWriteIdx;
    private int _rttCount;
    private long _framesSent;
    private long _acksReceived;
    private long _reconnectCount;
    private long _exceptionCount;
    private volatile bool _running;
    private volatile bool _disposed;

    public SecureFakePhoneClient(KeyPair phoneKeyPair, byte[] hostPublicKey, IPEndPoint targetEndPoint, IClock clock)
    {
        ArgumentNullException.ThrowIfNull(phoneKeyPair);
        ArgumentNullException.ThrowIfNull(hostPublicKey);
        ArgumentNullException.ThrowIfNull(targetEndPoint);
        ArgumentNullException.ThrowIfNull(clock);

        _phoneKeyPair = phoneKeyPair;
        _hostPublicKey = hostPublicKey.ToArray();
        _targetEndPoint = targetEndPoint;
        _clock = clock;
        _transport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
    }

    public bool IsEstablished { get { lock (_gate) return _session?.IsEstablished == true; } }
    public uint SessionId { get { lock (_gate) return _session?.SessionId ?? 0; } }
    public long FramesSent => Interlocked.Read(ref _framesSent);
    public long AcksReceived => Interlocked.Read(ref _acksReceived);
    public long ReconnectCount => Interlocked.Read(ref _reconnectCount);
    public long ExceptionCount => Interlocked.Read(ref _exceptionCount);
    public long LastReconnectDurationMs => Interlocked.Read(ref _lastReconnectDurationMs);
    public PadState LastSentState { get { lock (_gate) return _lastSentState; } }

    public void SetInputMode(FakePhoneScenario scenario, int rateHz)
    {
        Volatile.Write(ref _scenario, (int)scenario);
        Volatile.Write(ref _rateHz, Math.Clamp(rateHz, ProtocolConstants.MinInputRateHz, ProtocolConstants.MaxInputRateHz));
        Volatile.Write(ref _modeStartTicks, _clock.UtcNow.UtcTicks);
        Volatile.Write(ref _stepIndex, 0);
    }

    public async Task ConnectAsync(CancellationToken cancellationToken = default)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        _runCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        _running = true;
        StartTransportRx(_transport);
        BeginNewHandshake(recordDisconnectStart: false);
        _txTask = Task.Run(() => TxLoopAsync(_runCts.Token), _runCts.Token);

        while (!IsEstablished)
        {
            cancellationToken.ThrowIfCancellationRequested();
            await Task.Delay(10, cancellationToken).ConfigureAwait(false);
        }
    }

    public async Task SwitchEndPointAsync(IPEndPoint newTargetEndPoint, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(newTargetEndPoint);
        ObjectDisposedException.ThrowIf(_disposed, this);

        UdpTransport oldTransport;
        CancellationTokenSource? oldRxCts;
        Task oldRxTask;
        var nextTransport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));

        lock (_gate)
        {
            oldTransport = _transport;
            oldRxCts = _rxCts;
            oldRxTask = _rxTask;
            _targetEndPoint = newTargetEndPoint;
            _transport = nextTransport;
            _reconnectAttempt = 0;
            _nextReconnectTicks = 0;
        }

        oldRxCts?.Cancel();
        oldTransport.Dispose();
        try { await oldRxTask.ConfigureAwait(false); } catch { }

        if (!_disposed && _running)
        {
            StartTransportRx(nextTransport);
            BeginNewHandshake(recordDisconnectStart: true);
        }
    }

    public async Task SendByeAndStopAsync(ByeReason reason = ByeReason.User, CancellationToken cancellationToken = default)
    {
        _running = false;
        if (_runCts is not null)
        {
            _runCts.Cancel();
            if (_txTask is not null)
                try { await _txTask.ConfigureAwait(false); } catch { }
        }

        SecureSession? session;
        UdpTransport transport;
        IPEndPoint target;
        ulong counter;
        ushort msgId;
        lock (_gate)
        {
            session = _session;
            transport = _transport;
            target = _targetEndPoint;
            counter = _txCounter++;
            msgId = _msgId++;
        }

        if (session is { IsEstablished: true })
        {
            Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, session.SessionId, counter);
            if (FrameWriter.TryWriteBye(plain, in hdr, new ByePayload(reason, ProtocolErrorCode.None), new ReliablePrefix(msgId, 0), out int pLen) &&
                session.Encrypt(plain[..pLen], enc, out int eLen, out _))
            {
                transport.Send(enc[..eLen], target);
            }
        }

        await Task.Delay(30, cancellationToken).ConfigureAwait(false);
    }

    public double[] SnapshotRtts()
    {
        lock (_gate)
        {
            var arr = new double[_rttCount];
            int start = _rttCount == RttRingCapacity ? _rttWriteIdx : 0;
            for (int i = 0; i < _rttCount; i++)
                arr[i] = _rttRing[(start + i) % RttRingCapacity];
            Array.Sort(arr);
            return arr;
        }
    }

    public async ValueTask DisposeAsync()
    {
        if (_disposed) return;
        _disposed = true;
        _running = false;
        _runCts?.Cancel();
        _rxCts?.Cancel();
        _transport.Dispose();
        if (_txTask is not null) try { await _txTask.ConfigureAwait(false); } catch { }
        try { await _rxTask.ConfigureAwait(false); } catch { }
        lock (_gate) { _session?.Dispose(); _session = null; }
        _runCts?.Dispose();
        _rxCts?.Dispose();
    }

    private void StartTransportRx(UdpTransport transport)
    {
        _rxCts?.Dispose();
        _rxCts = CancellationTokenSource.CreateLinkedTokenSource(_runCts?.Token ?? CancellationToken.None);
        CancellationToken token = _rxCts.Token;
        _rxTask = Task.Run(async () =>
        {
            try
            {
                await transport.RunAsync((frame, _, _) => OnDatagram(frame), token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) { }
            catch (Exception) { Interlocked.Increment(ref _exceptionCount); }
        }, token);
    }

    private void BeginNewHandshake(bool recordDisconnectStart)
    {
        byte[]? msg0Bytes = null;
        UdpTransport transport;
        IPEndPoint target;

        lock (_gate)
        {
            _session?.Dispose();
            var s = SecureSession.CreateReconnectInitiator(_phoneKeyPair, _hostPublicKey, versionRange: ProtocolVersionRange.Current);
            Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
            if (s.TryWriteHandshakeFrame(new ReliablePrefix(_msgId++, 0), 1, buf, out int len, out _))
                msg0Bytes = buf[..len].ToArray();

            _session = s;
            _pendingMsg0 = msg0Bytes;
            _txCounter = 1;
            long now = _clock.UtcNow.UtcTicks;
            _lastHsSentTicks = now;
            _lastAckTicks = now;
            if (recordDisconnectStart && _disconnectStartTicks == 0)
                _disconnectStartTicks = now;
            transport = _transport;
            target = _targetEndPoint;
        }

        if (msg0Bytes is not null)
            transport.Send(msg0Bytes, target);
    }

    private async Task TxLoopAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested && _running)
        {
            try
            {
                long now = _clock.UtcNow.UtcTicks;
                TickTx(now);

                int rateHz = Volatile.Read(ref _rateHz);
                int delayMs = Math.Max(4, (int)Math.Round(1000.0 / Math.Max(1, rateHz)));
                await Task.Delay(delayMs, token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) { break; }
            catch (Exception) { Interlocked.Increment(ref _exceptionCount); }
        }
    }

    private void TickTx(long nowTicks)
    {
        SecureSession? session;
        byte[]? pendingMsg0;
        UdpTransport transport;
        IPEndPoint target;
        bool needNewHandshake = false;
        bool resendMsg0 = false;

        lock (_gate)
        {
            session = _session;
            transport = _transport;
            target = _targetEndPoint;
            pendingMsg0 = _pendingMsg0;

            if (session is null || !session.IsEstablished)
            {
                if (_nextReconnectTicks > 0 && nowTicks >= _nextReconnectTicks)
                {
                    _nextReconnectTicks = 0;
                    needNewHandshake = true;
                }
                else if (pendingMsg0 is not null && nowTicks - _lastHsSentTicks >= HandshakeRetryTicks)
                {
                    _lastHsSentTicks = nowTicks;
                    resendMsg0 = true;
                }
            }
            else if (nowTicks - _lastAckTicks >= AckTimeoutTicks)
            {
                int idx = Math.Min(_reconnectAttempt, ReconnectBackoffMs.Length - 1);
                int delayMs = ReconnectBackoffMs[idx];
                _reconnectAttempt++;
                _disconnectStartTicks = nowTicks;
                if (delayMs == 0)
                {
                    needNewHandshake = true;
                }
                else
                {
                    _session?.Dispose();
                    _session = null;
                    _pendingMsg0 = null;
                    _nextReconnectTicks = nowTicks + TimeSpan.FromMilliseconds(delayMs).Ticks;
                }
            }
        }

        if (needNewHandshake)
        {
            BeginNewHandshake(recordDisconnectStart: true);
            return;
        }

        if (resendMsg0 && pendingMsg0 is not null)
        {
            transport.Send(pendingMsg0, target);
            return;
        }

        if (session is { IsEstablished: true })
        {
            var scenario = (FakePhoneScenario)Volatile.Read(ref _scenario);
            double elapsedMs = Math.Max(0.0, (nowTicks - Volatile.Read(ref _modeStartTicks)) / (double)TimeSpan.TicksPerMillisecond);
            int step = Interlocked.Increment(ref _stepIndex) - 1;
            PadState state = FakePhoneRunner.EvaluateScenario(scenario, step, elapsedMs, 1000);
            SendEncryptedState(session, transport, target, in state, nowTicks);
        }
    }

    private void SendEncryptedState(SecureSession session, UdpTransport transport, IPEndPoint target, in PadState state, long nowTicks)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize + ProtocolConstants.AeadTagSize];

        ulong counter;
        lock (_gate)
        {
            if (_session != session || !session.IsEstablished) return;
            counter = _txCounter++;
            _lastSentState = state;
        }

        ulong tsUs = (ulong)(nowTicks / 10);
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, session.SessionId, counter);
        var payload = StatePayload.FromPadState(state, PadButtons.None, tsUs);
        if (FrameWriter.TryWriteState(plain, in hdr, in payload, out int pLen) &&
            session.Encrypt(plain[..pLen], enc, out int eLen, out _))
        {
            transport.Send(enc[..eLen], target);
            Interlocked.Increment(ref _framesSent);
        }
    }

    private void OnDatagram(ReadOnlySpan<byte> frame)
    {
        if (!FrameReader.TryReadHeader(frame, out FrameHeader header, out _, out _))
            return;

        SecureSession? session;
        lock (_gate) session = _session;
        if (session is null) return;

        if (!session.IsEstablished)
        {
            if (header.Type == MessageType.HsMsg && session.TryReadHandshakeFrame(frame, out _, out _) && session.IsEstablished)
            {
                long now = _clock.UtcNow.UtcTicks;
                lock (_gate)
                {
                    _pendingMsg0 = null;
                    _lastAckTicks = now;
                    _reconnectAttempt = 0;
                    if (_disconnectStartTicks > 0)
                    {
                        long ms = (now - _disconnectStartTicks) / TimeSpan.TicksPerMillisecond;
                        Interlocked.Exchange(ref _lastReconnectDurationMs, ms);
                        Interlocked.Increment(ref _reconnectCount);
                        _disconnectStartTicks = 0;
                    }
                }
            }
            return;
        }

        if ((header.Flags & FrameFlags.Encrypted) == 0 || header.SessionId != session.SessionId)
            return;

        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        if (!session.TryDecrypt(frame, plain, out int plainLen, out _))
            return;

        if (!FrameReader.TryReadHeader(plain[..plainLen], out FrameHeader innerHdr, out ReadOnlySpan<byte> body, out _))
            return;

        if (innerHdr.Type == MessageType.Ack && FrameReader.TryReadAck(body, out AckPayload ack, out _))
        {
            long now = _clock.UtcNow.UtcTicks;
            ulong nowUs = (ulong)(now / 10);
            double rttMs = nowUs >= ack.EchoedPhoneTimestampUs ? (nowUs - ack.EchoedPhoneTimestampUs) / 1000.0 : 0.0;
            lock (_gate)
            {
                _lastAckTicks = now;
                _rttRing[_rttWriteIdx] = rttMs;
                _rttWriteIdx = (_rttWriteIdx + 1) % RttRingCapacity;
                if (_rttCount < RttRingCapacity) _rttCount++;
            }
            Interlocked.Increment(ref _acksReceived);
        }
    }
}
