using System.Net;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.Session;

public sealed class PairingTests
{
    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void Accept_BothConfirm_PersistsPeerAndMatchesComparisonCode(bool hostConfirmsFirst)
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);
        var phoneEp = new IPEndPoint(IPAddress.Loopback, 50001);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var phoneTransport = network.CreateEndpoint(phoneEp);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock, "Gaming-PC");
        hostTransport.OnReceive = host.OnDatagramReceived;

        string? receivedDeviceName = null;
        string? receivedCode6 = null;
        window.RequestReceived += (name, code) =>
        {
            receivedDeviceName = name;
            receivedCode6 = code;
        };

        TrustedDeviceRecord? hostSaved = null;
        host.PairingSucceeded += r => hostSaved = r;

        using var phone = new TestPhonePairer(phoneTransport, hostEp, "Pixel 9", clock);
        phoneTransport.OnReceive = phone.OnDatagramReceived;

        window.Open();
        Assert.True(window.IsOpen);
        phone.Start();
        network.Pump();

        Assert.NotNull(receivedCode6);
        Assert.Equal("Pixel 9", receivedDeviceName);
        Assert.Equal(phone.ComparisonCode, receivedCode6);
        Assert.Equal(6, receivedCode6!.Length);
        Assert.Empty(store.GetDevices());
        Assert.False(phone.IsPersisted);

        if (hostConfirmsFirst)
        {
            Assert.True(window.ConfirmActiveRequest());
            network.Pump();
            Assert.Empty(store.GetDevices());
            Assert.False(phone.IsPersisted);

            phone.Confirm();
            network.Pump();
        }
        else
        {
            phone.Confirm();
            network.Pump();
            Assert.Empty(store.GetDevices());
            Assert.False(phone.IsPersisted);

            Assert.True(window.ConfirmActiveRequest());
            network.Pump();
        }

        Assert.NotNull(hostSaved);
        Assert.Single(store.GetDevices());
        Assert.Equal("Pixel 9", store.GetDevices()[0].Name);
        Assert.True(store.GetDevices()[0].PublicKey.SequenceEqual(phone.PublicKey));
        Assert.True(phone.IsPersisted);
        Assert.Equal("Gaming-PC", phone.PersistedHostName);
        Assert.True(phone.PersistedHostPublicKey!.SequenceEqual(store.GetHostIdentity()!.PublicKey));
        Assert.False(window.IsOpen);

        // Verify persisted static keys succeed in a subsequent Noise IK reconnect handshake.
        HostIdentityKeyPair hostIdentity = store.GetHostIdentity()!;
        using KeyPair hostKp = SecureSession.CreateStaticKeyPair(hostIdentity.PrivateKey);
        using SecureSession reconnectPhone = SecureSession.CreateReconnectInitiator(phone.StaticKeyPair, hostIdentity.PublicKey);
        using SecureSession reconnectHost = SecureSession.CreateReconnectResponder(hostKp, new ReadOnlyMemory<byte>(phone.PublicKey));
        Span<byte> frame = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(reconnectPhone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, frame, out int written, out _));
        Assert.True(reconnectHost.TryReadHandshakeFrame(frame[..written], out _, out _));
        Assert.True(reconnectHost.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, frame, out written, out _));
        Assert.True(reconnectPhone.TryReadHandshakeFrame(frame[..written], out _, out _));
        Assert.True(reconnectPhone.IsEstablished);
        Assert.True(reconnectHost.IsEstablished);
    }

    [Fact]
    public void DeclineByHost_FailsWithoutPersisting()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);
        var phoneEp = new IPEndPoint(IPAddress.Loopback, 50002);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var phoneTransport = network.CreateEndpoint(phoneEp);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock);
        hostTransport.OnReceive = host.OnDatagramReceived;

        string? hostFail = null;
        host.PairingFailed += msg => hostFail = msg;

        using var phone = new TestPhonePairer(phoneTransport, hostEp, "PhoneA", clock);
        phoneTransport.OnReceive = phone.OnDatagramReceived;

        window.Open();
        phone.Start();
        network.Pump();

        phone.Confirm();
        network.Pump();
        Assert.True(window.DeclineActiveRequest());
        network.Pump();

        Assert.NotNull(hostFail);
        Assert.NotNull(phone.FailureReason);
        Assert.False(phone.IsPersisted);
        Assert.Empty(store.GetDevices());
        Assert.Equal(1, window.FailedAttempts);
        Assert.True(window.IsOpen);
    }

    [Fact]
    public void DeclineByPhone_FailsWithoutPersisting()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);
        var phoneEp = new IPEndPoint(IPAddress.Loopback, 50003);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var phoneTransport = network.CreateEndpoint(phoneEp);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock);
        hostTransport.OnReceive = host.OnDatagramReceived;

        string? hostFail = null;
        host.PairingFailed += msg => hostFail = msg;

        using var phone = new TestPhonePairer(phoneTransport, hostEp, "PhoneA", clock);
        phoneTransport.OnReceive = phone.OnDatagramReceived;

        window.Open();
        phone.Start();
        network.Pump();

        Assert.True(window.ConfirmActiveRequest());
        network.Pump();
        phone.Cancel();
        network.Pump();

        Assert.NotNull(hostFail);
        Assert.NotNull(phone.FailureReason);
        Assert.False(phone.IsPersisted);
        Assert.Empty(store.GetDevices());
        Assert.Equal(1, window.FailedAttempts);
        Assert.True(window.IsOpen);
    }

    [Fact]
    public void Timeout120Seconds_ClosesWindowAndAbortsActiveRequest()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);
        var phoneEp = new IPEndPoint(IPAddress.Loopback, 50004);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var phoneTransport = network.CreateEndpoint(phoneEp);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock);
        hostTransport.OnReceive = host.OnDatagramReceived;

        PairingWindowCloseReason? closeReason = null;
        window.Closed += r => closeReason = r;

        using var phone = new TestPhonePairer(phoneTransport, hostEp, "PhoneTimeout", clock);
        phoneTransport.OnReceive = phone.OnDatagramReceived;

        window.Open();
        phone.Start();
        network.Pump();

        clock.Advance(TimeSpan.FromSeconds(119));
        Assert.True(window.IsOpen);
        Assert.True(window.HasActiveRequest);

        clock.Advance(TimeSpan.FromSeconds(1));
        network.Pump();

        Assert.False(window.IsOpen);
        Assert.False(window.HasActiveRequest);
        Assert.Equal(PairingWindowCloseReason.Expired, closeReason);
        Assert.NotNull(phone.FailureReason);
        Assert.False(phone.IsPersisted);
        Assert.Empty(store.GetDevices());

        // Subsequent request after window expiration must be dropped silently.
        using var lateTransport = network.CreateEndpoint(new IPEndPoint(IPAddress.Loopback, 50005));
        using var latePhone = new TestPhonePairer(lateTransport, hostEp, "LatePhone", clock);
        lateTransport.OnReceive = latePhone.OnDatagramReceived;
        latePhone.Start();
        network.Pump();
        Assert.Equal(ProtocolErrorCode.None, latePhone.LastErrorCode);
        Assert.Null(latePhone.ComparisonCode);
        Assert.Null(latePhone.FailureReason);
    }

    [Fact]
    public void ThreeAttemptLimit_ClosesWindowAfterThreeFailedOrDeclinedAttempts()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock);
        hostTransport.OnReceive = host.OnDatagramReceived;

        PairingWindowCloseReason? closeReason = null;
        window.Closed += r => closeReason = r;

        window.Open();

        for (int attempt = 1; attempt <= 3; attempt++)
        {
            var ep = new IPEndPoint(IPAddress.Loopback, 50100 + attempt);
            using var phoneTransport = network.CreateEndpoint(ep);
            using var phone = new TestPhonePairer(phoneTransport, hostEp, $"Phone-{attempt}", clock);
            phoneTransport.OnReceive = phone.OnDatagramReceived;

            phone.Start();
            network.Pump();
            Assert.True(window.DeclineActiveRequest());
            network.Pump();

            Assert.Equal(attempt, window.FailedAttempts);
            if (attempt < 3)
                Assert.True(window.IsOpen);
            else
                Assert.False(window.IsOpen);
        }

        Assert.Equal(PairingWindowCloseReason.MaxAttemptsReached, closeReason);

        var fourthEp = new IPEndPoint(IPAddress.Loopback, 50104);
        using var fourthTransport = network.CreateEndpoint(fourthEp);
        using var fourthPhone = new TestPhonePairer(fourthTransport, hostEp, "Phone-4", clock);
        fourthTransport.OnReceive = fourthPhone.OnDatagramReceived;
        fourthPhone.Start();
        network.Pump();

        Assert.Equal(ProtocolErrorCode.None, fourthPhone.LastErrorCode);
        Assert.Null(fourthPhone.ComparisonCode);
        Assert.Null(fourthPhone.FailureReason);
        Assert.Empty(store.GetDevices());

        // Re-opening resets attempt counter.
        window.Open();
        Assert.True(window.IsOpen);
        Assert.Equal(0, window.FailedAttempts);
    }

    [Fact]
    public void MismatchedCodes_SimulatedMitm_FailsWithoutPersisting()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);
        var phoneEp = new IPEndPoint(IPAddress.Loopback, 50201);
        var mitmToHostEp = new IPEndPoint(IPAddress.Loopback, 50202);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var phoneTransport = network.CreateEndpoint(phoneEp);
        using var mitmToHostTransport = network.CreateEndpoint(mitmToHostEp);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock);
        hostTransport.OnReceive = host.OnDatagramReceived;

        string? hostCode6 = null;
        window.RequestReceived += (_, code) => hostCode6 = code;

        // Simulated active MITM terminating Noise XX with the phone and opening a separate Noise XX with the host.
        using KeyPair mitmPhoneSideKp = SecureSession.GenerateStaticKeyPair();
        using KeyPair mitmHostSideKp = SecureSession.GenerateStaticKeyPair();
        using SecureSession mitmAsHost = SecureSession.CreatePairingResponder(mitmPhoneSideKp);
        using SecureSession mitmAsPhone = SecureSession.CreatePairingInitiator(mitmHostSideKp);

        using var phone = new TestPhonePairer(phoneTransport, hostEp, "VictimPhone", clock);
        phoneTransport.OnReceive = phone.OnDatagramReceived;

        bool mitmDone = false;
        network.InterceptPhoneToHost = (src, dst, frame) =>
        {
            if (src.Equals(phoneEp) && dst.Equals(hostEp) && !mitmDone)
            {
                if (FrameReader.TryReadHeader(frame, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _) &&
                    hdr.Type == MessageType.HsMsg &&
                    FrameReader.TryUnwrapReliable(in hdr, payload, out _, out ReliablePrefix rel, out ReadOnlySpan<byte> body, out _) &&
                    FrameReader.TryReadHsMsgSpan(body, out HsPattern pat, out byte idx, out ReadOnlySpan<byte> noise, out _))
                {
                    if (idx == 0)
                    {
                        mitmAsHost.TryReadHandshakeMessage(pat, 0, noise, out _);
                        Span<byte> m1 = stackalloc byte[ProtocolConstants.MaxFrameSize];
                        mitmAsHost.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, m1, out int m1Len, out _);
                        hostTransport.Send(m1[..m1Len], phoneEp);

                        Span<byte> hostM0 = stackalloc byte[ProtocolConstants.MaxFrameSize];
                        mitmAsPhone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, hostM0, out int hostM0Len, out _);
                        mitmToHostTransport.Send(hostM0[..hostM0Len], hostEp);
                        return true;
                    }

                    if (idx == 2)
                    {
                        mitmAsHost.TryReadHandshakeMessage(pat, 2, noise, out _);
                        return true;
                    }
                }
            }

            return false;
        };

        mitmToHostTransport.OnReceive = (frame, _, _) =>
        {
            if (mitmAsPhone.TryReadHandshakeFrame(frame, out _, out _))
            {
                Span<byte> hostM2 = stackalloc byte[ProtocolConstants.MaxFrameSize];
                mitmAsPhone.TryWriteHandshakeFrame(new ReliablePrefix(2, 0), 2, hostM2, out int hostM2Len, out _);
                mitmToHostTransport.Send(hostM2[..hostM2Len], hostEp);

                Span<byte> op = stackalloc byte[PairingCodec.MaxEncodedBytes];
                PairingCodec.TryEncodeHelloName("VictimPhone", op, out int opLen);
                Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
                Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
                var h = new FrameHeader(ProtocolConstants.Version1, MessageType.Layout, FrameFlags.Reliable, mitmAsPhone.SessionId, 0);
                FrameWriter.TryWriteLayout(plain, in h, new ReliablePrefix(3, 0), new LayoutPayload(PairingCodec.PairingLayoutHash, 0, 1, op[..opLen].ToArray()), out int pLen);
                mitmAsPhone.Encrypt(plain[..pLen], enc, out int eLen, out _);
                mitmToHostTransport.Send(enc[..eLen], hostEp);
                mitmDone = true;
            }
        };

        window.Open();
        phone.Start();
        network.Pump();

        Assert.NotNull(phone.ComparisonCode);
        Assert.NotNull(hostCode6);
        Assert.NotEqual(phone.ComparisonCode, hostCode6);

        // User sees mismatched codes and declines on host (and phone cancels).
        Assert.True(window.DeclineActiveRequest());
        phone.Cancel();
        network.Pump();

        Assert.Empty(store.GetDevices());
        Assert.False(phone.IsPersisted);
        Assert.Equal(1, window.FailedAttempts);
    }

    [Fact]
    public void ConcurrentSecondPairingRequest_IsRejectedWithoutDisruptingActiveRequest()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        var network = new InMemoryNetwork();
        var hostEp = new IPEndPoint(IPAddress.Loopback, 45821);
        var phone1Ep = new IPEndPoint(IPAddress.Loopback, 50301);
        var phone2Ep = new IPEndPoint(IPAddress.Loopback, 50302);

        using var hostTransport = network.CreateEndpoint(hostEp);
        using var phone1Transport = network.CreateEndpoint(phone1Ep);
        using var phone2Transport = network.CreateEndpoint(phone2Ep);
        using var window = new PairingWindow(clock);
        using var host = new PairingHost(hostTransport, store, window, clock, "MainPC");
        hostTransport.OnReceive = host.OnDatagramReceived;

        using var phone1 = new TestPhonePairer(phone1Transport, hostEp, "PhoneOne", clock);
        phone1Transport.OnReceive = phone1.OnDatagramReceived;
        using var phone2 = new TestPhonePairer(phone2Transport, hostEp, "PhoneTwo", clock);
        phone2Transport.OnReceive = phone2.OnDatagramReceived;

        window.Open();
        phone1.Start();
        network.Pump();

        Assert.True(window.HasActiveRequest);
        Assert.NotNull(phone1.ComparisonCode);

        // Second concurrent pairing request arrives while PhoneOne is active.
        phone2.Start();
        network.Pump();

        Assert.Equal(ProtocolErrorCode.None, phone2.LastErrorCode);
        Assert.Null(phone2.ComparisonCode);
        Assert.Null(phone2.FailureReason);
        Assert.False(phone2.IsPersisted);
        Assert.Equal(0, window.FailedAttempts);

        // First active request still completes cleanly when both confirm.
        phone1.Confirm();
        Assert.True(window.ConfirmActiveRequest());
        network.Pump();

        Assert.True(phone1.IsPersisted);
        Assert.Single(store.GetDevices());
        Assert.Equal("PhoneOne", store.GetDevices()[0].Name);
    }

    private sealed class InMemoryNetwork
    {
        private readonly Dictionary<EndPoint, EndpointTransport> _endpoints = new();
        private readonly Queue<(EndPoint Src, EndPoint Dst, byte[] Data)> _queue = new();

        public Func<EndPoint, EndPoint, byte[], bool>? InterceptPhoneToHost { get; set; }

        public EndpointTransport CreateEndpoint(EndPoint ep)
        {
            var t = new EndpointTransport(this, ep);
            _endpoints[ep] = t;
            return t;
        }

        public void Enqueue(EndPoint src, EndPoint dst, ReadOnlySpan<byte> data) =>
            _queue.Enqueue((src, dst, data.ToArray()));

        public void Pump()
        {
            int guard = 0;
            while (_queue.Count > 0 && guard++ < 500)
            {
                var (src, dst, data) = _queue.Dequeue();
                if (InterceptPhoneToHost is not null && InterceptPhoneToHost(src, dst, data))
                    continue;

                if (_endpoints.TryGetValue(dst, out EndpointTransport? target))
                    target.OnReceive?.Invoke(data, src, 0);
            }
        }
    }

    private sealed class EndpointTransport(InMemoryNetwork net, EndPoint local) : ITransport
    {
        public EndPoint LocalEndPoint { get; } = local;
        public DatagramReceiveHandler? OnReceive { get; set; }

        public int Send(ReadOnlySpan<byte> datagram, EndPoint remoteEndPoint)
        {
            net.Enqueue(LocalEndPoint, remoteEndPoint, datagram);
            return datagram.Length;
        }

        public Task RunAsync(DatagramReceiveHandler onDatagram, CancellationToken cancellationToken = default) => Task.CompletedTask;

        public void Dispose() { }
    }

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly List<TrustedDeviceRecord> _devices = new();
        private HostIdentityKeyPair? _identity;

        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => _devices.ToList();
        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record)
        {
            record = _devices.FirstOrDefault(d => d.DeviceId == deviceId);
            return record is not null;
        }

        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            foreach (var d in _devices)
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
        public bool ForgetDevice(string deviceId) => _devices.RemoveAll(d => d.DeviceId == deviceId) > 0;
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) => _identity = identity;
        public HostIdentityKeyPair GetOrCreateHostIdentity()
        {
            if (_identity is null)
            {
                using KeyPair kp = SecureSession.GenerateStaticKeyPair();
                _identity = new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
            }
            return _identity;
        }
        public bool DeleteHostIdentity() { _identity = null; return true; }
    }

    private sealed class TestPhonePairer : IDisposable
    {
        private readonly ITransport _transport;
        private readonly EndPoint _hostEp;
        private readonly string _deviceName;
        private readonly SecureSession _session;
        private ushort _nextMsgId = 2;
        private bool _localConfirmed;
        private bool _hostCommitted;

        public TestPhonePairer(ITransport transport, EndPoint hostEp, string deviceName, FakeClock _)
        {
            _transport = transport;
            _hostEp = hostEp;
            _deviceName = deviceName;
            StaticKeyPair = SecureSession.GenerateStaticKeyPair();
            _session = SecureSession.CreatePairingInitiator(StaticKeyPair);
        }

        public ITransport Transport => _transport;
        public KeyPair StaticKeyPair { get; }
        public byte[] PublicKey => StaticKeyPair.PublicKey;
        public string? ComparisonCode => _session.ComparisonCode;
        public ProtocolErrorCode LastErrorCode { get; private set; }
        public string? FailureReason { get; private set; }
        public bool IsPersisted { get; private set; }
        public string? PersistedHostName { get; private set; }
        public byte[]? PersistedHostPublicKey { get; private set; }

        public void Start()
        {
            Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Assert.True(_session.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int written, out _));
            _transport.Send(buf[..written], _hostEp);
        }

        public void Confirm()
        {
            _localConfirmed = true;
            SendLayoutOp(PairingOp.Confirm);
            TryPersist();
        }

        public void Cancel()
        {
            if (_session.IsEstablished)
            {
                Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
                Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
                var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, _session.SessionId, 0);
                var payload = new ByePayload(ByeReason.User, ProtocolErrorCode.AuthFailed);
                FrameWriter.TryWriteBye(plain, in hdr, in payload, new ReliablePrefix(_nextMsgId++, 0), out int pLen);
                _session.Encrypt(plain[..pLen], enc, out int eLen, out _);
                _transport.Send(enc[..eLen], _hostEp);
            }
            FailureReason = "Cancelled";
        }

        public void OnDatagramReceived(ReadOnlySpan<byte> frame, EndPoint remote, int ifIndex)
        {
            if (!FrameReader.TryReadHeader(frame, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _))
                return;

            if ((hdr.Flags & FrameFlags.Encrypted) == 0)
            {
                if (hdr.Type == MessageType.Error && FrameReader.TryReadError(payload, out ErrorPayload err, out _))
                {
                    LastErrorCode = err.ErrorCode;
                    FailureReason = $"Error:{err.ErrorCode}";
                    return;
                }

                if (hdr.Type == MessageType.HsMsg && _session.TryReadHandshakeFrame(frame, out _, out _))
                {
                    Span<byte> m2 = stackalloc byte[ProtocolConstants.MaxFrameSize];
                    Assert.True(_session.TryWriteHandshakeFrame(new ReliablePrefix(_nextMsgId++, 0), 2, m2, out int m2Len, out _));
                    _transport.Send(m2[..m2Len], _hostEp);

                    Span<byte> nameBuf = stackalloc byte[PairingCodec.MaxEncodedBytes];
                    PairingCodec.TryEncodeHelloName(_deviceName, nameBuf, out int nLen);
                    SendEncryptedLayout(nameBuf[..nLen]);
                }
                return;
            }

            Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
            if (!_session.TryDecrypt(frame, plain, out int pLen, out _))
                return;

            if (!FrameReader.TryReadHeader(plain[..pLen], out FrameHeader inner, out ReadOnlySpan<byte> innerPayload, out _) ||
                !FrameReader.TryUnwrapReliable(in inner, innerPayload, out bool hasRel, out ReliablePrefix rel, out ReadOnlySpan<byte> body, out _))
            {
                return;
            }

            if (hasRel)
                SendAck(rel.MsgId);

            if (inner.Type == MessageType.Bye)
            {
                FailureReason = "Declined";
            }
            else if (inner.Type == MessageType.Layout &&
                     FrameReader.TryReadLayout(body, out LayoutPayload layout, out _) &&
                     PairingCodec.TryDecode(in layout, out PairingOp op, out string name))
            {
                if (op == PairingOp.HelloName)
                    PersistedHostName = name;
                else if (op == PairingOp.Commit)
                {
                    _hostCommitted = true;
                    TryPersist();
                }
            }
        }

        private void SendLayoutOp(PairingOp op)
        {
            Span<byte> buf = stackalloc byte[1];
            PairingCodec.TryEncodeOp(op, buf, out int len);
            SendEncryptedLayout(buf[..len]);
        }

        private void SendEncryptedLayout(ReadOnlySpan<byte> data)
        {
            Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Layout, FrameFlags.Reliable, _session.SessionId, 0);
            var payload = new LayoutPayload(PairingCodec.PairingLayoutHash, 0, 1, data.ToArray());
            FrameWriter.TryWriteLayout(plain, in hdr, new ReliablePrefix(_nextMsgId++, 0), in payload, out int pLen);
            _session.Encrypt(plain[..pLen], enc, out int eLen, out _);
            _transport.Send(enc[..eLen], _hostEp);
        }

        private void SendAck(ushort ackMsgId)
        {
            Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Ack, FrameFlags.None, _session.SessionId, 0);
            var ack = new AckPayload(0, 0, 0, 0, 0, 0, 0, ackMsgId);
            FrameWriter.TryWriteAck(plain, in hdr, in ack, out int pLen);
            _session.Encrypt(plain[..pLen], enc, out int eLen, out _);
            _transport.Send(enc[..eLen], _hostEp);
        }

        private void TryPersist()
        {
            if (_localConfirmed && _hostCommitted && _session.IsEstablished)
            {
                IsPersisted = true;
                PersistedHostPublicKey = _session.RemoteStaticPublicKey.ToArray();
            }
        }

        public void Dispose()
        {
            _session.Dispose();
            StaticKeyPair.Dispose();
        }
    }
}
