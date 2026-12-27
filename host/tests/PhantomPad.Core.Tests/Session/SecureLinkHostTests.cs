using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Pad;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.Session;

public sealed class SecureLinkHostTests
{
    [Fact]
    public void NoiseIK_TrustedDevice_ReconnectsWithoutCode_AndEncryptsStateAckPingBye()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();

        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey),
            "Pixel 9",
            phoneKp.PublicKey,
            clock.UtcNow,
            clock.UtcNow));

        var transport = new RecordingTransport();
        var pad = new FakePad();
        using var host = new SecureLinkHost(
            transport,
            store,
            pad,
            clock,
            new SecureLinkHostOptions { HostName = "TestPC", AckInterval = TimeSpan.Zero });

        string? connectedName = null;
        host.DeviceConnected += name => connectedName = name;

        var phoneEp = new IPEndPoint(IPAddress.Loopback, 51001);
        using SecureSession phone = SecureSession.CreateReconnectInitiator(
            phoneKp,
            hostId.PublicKey,
            versionRange: new ProtocolVersionRange(1, 2));

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int m0Len, out _));
        host.OnDatagramReceived(buf[..m0Len], phoneEp, 1);

        Assert.Single(transport.Sent);
        Assert.Null(phone.ComparisonCode);
        Assert.True(phone.TryReadHandshakeFrame(transport.Sent[0].Data, out _, out ProtocolErrorCode readErr));
        Assert.Equal(ProtocolErrorCode.None, readErr);
        Assert.True(phone.IsEstablished);
        Assert.Equal((byte)1, phone.NegotiatedVersion);
        Assert.Equal((byte)1, host.NegotiatedVersion);
        Assert.Equal("Pixel 9", connectedName);
        Assert.False(pad.IsPlugged); // Only plugs on first valid encrypted STATE

        transport.Sent.Clear();

        // Send encrypted STATE
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var stateHdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, phone.SessionId, 1);
        var statePayload = StatePayload.FromPadState(PadState.Neutral with { Buttons = PadButtons.A }, PadButtons.A, 123_456);
        Assert.True(FrameWriter.TryWriteState(plain, in stateHdr, in statePayload, out int pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        host.OnDatagramReceived(enc[..eLen], phoneEp, 1);

        Assert.True(pad.IsPlugged);
        Assert.Equal(SessionState.Active, host.SessionState);
        Assert.Equal(PadButtons.A, pad.Submissions[^1].Buttons);

        // Host replied with encrypted reliable CONFIG (type 0x80) and encrypted ACK (type 0x20)
        Assert.Equal(2, transport.Sent.Count);
        Assert.True((transport.Sent[0].Data[4] & (byte)FrameFlags.Encrypted) != 0);
        Assert.True(phone.TryDecrypt(transport.Sent[0].Data, plain, out int cfgPlainLen, out _));
        Assert.True(FrameReader.TryReadHeader(plain[..cfgPlainLen], out FrameHeader cfgHdr, out _, out _));
        Assert.Equal(MessageType.Config, cfgHdr.Type);

        Assert.True((transport.Sent[1].Data[4] & (byte)FrameFlags.Encrypted) != 0);
        Assert.True(phone.TryDecrypt(transport.Sent[1].Data, plain, out int ackPlainLen, out _));
        Assert.True(FrameReader.TryReadHeader(plain[..ackPlainLen], out FrameHeader ackHdr, out ReadOnlySpan<byte> ackBody, out _));
        Assert.Equal(MessageType.Ack, ackHdr.Type);
        Assert.True(FrameReader.TryReadAck(ackBody, out AckPayload ack, out _));
        Assert.Equal(1ul, ack.AckCounter);

        transport.Sent.Clear();

        // Send encrypted BYE -> unplugs pad
        var byeHdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, phone.SessionId, 2);
        Assert.True(FrameWriter.TryWriteBye(plain, in byeHdr, new ByePayload(ByeReason.User, ProtocolErrorCode.None), new ReliablePrefix(2, 0), out pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out eLen, out _));
        host.OnDatagramReceived(enc[..eLen], phoneEp, 1);

        Assert.False(pad.IsPlugged);
        Assert.Equal(SessionState.Ended, host.SessionState);
    }

    [Fact]
    public void RevokedKey_And_UnknownKey_GetSilentDrops()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();

        using KeyPair revokedKp = SecureSession.GenerateStaticKeyPair();
        using KeyPair unknownKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(revokedKp.PublicKey),
            "RevokedPhone",
            revokedKp.PublicKey,
            clock.UtcNow,
            clock.UtcNow,
            revoked: true));

        var transport = new RecordingTransport();
        var pad = new FakePad();
        using var host = new SecureLinkHost(transport, store, pad, clock);

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];

        using (SecureSession revokedClient = SecureSession.CreateReconnectInitiator(revokedKp, hostId.PublicKey, versionRange: ProtocolVersionRange.Current))
        {
            Assert.True(revokedClient.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int len, out _));
            host.OnDatagramReceived(buf[..len], new IPEndPoint(IPAddress.Loopback, 51010), 1);
        }

        using (SecureSession unknownClient = SecureSession.CreateReconnectInitiator(unknownKp, hostId.PublicKey, versionRange: ProtocolVersionRange.Current))
        {
            Assert.True(unknownClient.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int len, out _));
            host.OnDatagramReceived(buf[..len], new IPEndPoint(IPAddress.Loopback, 51011), 1);
        }

        Assert.Empty(transport.Sent);
        Assert.False(pad.IsPlugged);
        Assert.Equal(SessionState.Idle, host.SessionState);
    }

    [Fact]
    public void UnauthenticatedAndPlaintextFrames_DroppedSilently_ExceptRateLimitedDiscoveryAndOneShotVersionMismatch()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();

        var transport = new RecordingTransport();
        var pad = new FakePad();
        using var host = new SecureLinkHost(transport, store, pad, clock, new SecureLinkHostOptions { HostName = "HostBox", DiscoveryArmed = true });

        var ep = new IPEndPoint(IPAddress.Loopback, 51020);
        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];

        // 1. Plaintext STATE, PING, BYE, XX HS_MSG, garbage, and unknown type (0x40 HELLO) all dropped silently.
        var stateHdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, 123, 1);
        Assert.True(FrameWriter.TryWriteState(buf, in stateHdr, StatePayload.FromPadState(PadState.Neutral with { Buttons = PadButtons.B }, PadButtons.None, 100), out int len));
        host.OnDatagramReceived(buf[..len], ep, 1);

        var pingHdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Ping, FrameFlags.None, 123, 2);
        Assert.True(FrameWriter.TryWritePing(buf, in pingHdr, new PingPayload(100), out len));
        host.OnDatagramReceived(buf[..len], ep, 1);

        using (KeyPair rogueKp = SecureSession.GenerateStaticKeyPair())
        using (SecureSession xxInit = SecureSession.CreatePairingInitiator(rogueKp))
        {
            Assert.True(xxInit.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out len, out _));
            host.OnDatagramReceived(buf[..len], ep, 1);
        }

        // Raw HELLO-like header (type 0x40)
        Assert.True(FrameWriter.TryWriteHeader(buf, new FrameHeader(ProtocolConstants.Version1, (MessageType)0x40, FrameFlags.None, 0, 1), out int hdrLen));
        buf.Slice(hdrLen, 40).Clear();
        host.OnDatagramReceived(buf[..(hdrLen + 40)], ep, 1);

        Assert.Empty(transport.Sent);
        Assert.False(pad.IsPlugged);

        // 2. Discovery: 1st reply succeeds with fixed-size DISCOVER_RESP, 2nd within 1s is rate-limited (silent drop).
        var discHdr = new FrameHeader(ProtocolConstants.Version1, MessageType.DiscoverReq, FrameFlags.None, 0, 1);
        Assert.True(FrameWriter.TryWriteDiscoverReq(buf, in discHdr, new DiscoverReqPayload(1, 1, 0, 0xCAFEBABEu), out len));
        host.OnDatagramReceived(buf[..len], ep, 1);
        host.OnDatagramReceived(buf[..len], ep, 1);

        Assert.Single(transport.Sent);
        Assert.True(FrameReader.TryReadHeader(transport.Sent[0].Data, out FrameHeader respHdr, out ReadOnlySpan<byte> respBody, out _));
        Assert.Equal(MessageType.DiscoverResp, respHdr.Type);
        Assert.True(FrameReader.TryReadDiscoverResp(respBody, out DiscoverRespPayload resp, out _));
        Assert.Equal(0xCAFEBABEu, resp.EchoedProbeTag);
        Assert.Equal("HostBox", resp.HostName);
        int firstRespLen = transport.Sent[0].Data.Length;

        clock.Advance(TimeSpan.FromSeconds(1));
        host.OnDatagramReceived(buf[..len], ep, 1);
        Assert.Equal(2, transport.Sent.Count);
        Assert.Equal(firstRespLen, transport.Sent[1].Data.Length);

        transport.Sent.Clear();

        // 3. Version mismatch on outer header -> one-shot ERROR(UnsupportedVersion), 2nd from same source dropped.
        Assert.True(FrameWriter.TryWriteHeader(buf, new FrameHeader(2, MessageType.HsMsg, FrameFlags.Reliable, 0, 9), out _));
        host.OnDatagramReceived(buf[..ProtocolConstants.HeaderSize], ep, 1);
        host.OnDatagramReceived(buf[..ProtocolConstants.HeaderSize], ep, 1);

        Assert.Single(transport.Sent);
        Assert.True(FrameReader.TryReadHeader(transport.Sent[0].Data, out FrameHeader errHdr, out ReadOnlySpan<byte> errBody, out _));
        Assert.Equal(MessageType.Error, errHdr.Type);
        Assert.True(FrameReader.TryReadError(errBody, out ErrorPayload errPayload, out _));
        Assert.Equal(ProtocolErrorCode.UnsupportedVersion, errPayload.ErrorCode);
        Assert.Equal((byte)2, errPayload.OffendingVersion);
    }

    [Fact]
    public void HandshakeRateLimit_EnforcesPerSource3PerSec_AndGlobal10PerSec_BeforeCrypto()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();

        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey),
            "TrustedPhone",
            phoneKp.PublicKey,
            clock.UtcNow,
            clock.UtcNow));

        var transport = new RecordingTransport();
        var pad = new FakePad();
        using var host = new SecureLinkHost(transport, store, pad, clock);

        byte[] BuildMsg0()
        {
            using SecureSession init = SecureSession.CreateReconnectInitiator(phoneKp, hostId.PublicKey, versionRange: ProtocolVersionRange.Current);
            Span<byte> f = stackalloc byte[ProtocolConstants.MaxFrameSize];
            Assert.True(init.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, f, out int w, out _));
            return f[..w].ToArray();
        }

        // 1. Per-source limit = 3/s: 4th attempt from same endpoint within 1s is dropped silently.
        var srcA = new IPEndPoint(IPAddress.Loopback, 52001);
        for (int i = 0; i < 4; i++)
            host.OnDatagramReceived(BuildMsg0(), srcA, 1);

        Assert.Equal(3, transport.Sent.Count);

        // Advance 1s -> window resets, source A allowed again.
        clock.Advance(TimeSpan.FromSeconds(1));
        transport.Sent.Clear();

        // 2. Global limit = 10/s across multiple sources:
        // Send 3 from src1, 3 from src2, 3 from src3, 2 from src4 (= 11 total). 11th must be dropped!
        for (int s = 0; s < 3; s++)
        {
            var ep = new IPEndPoint(new IPAddress([10, 0, 0, (byte)(1 + s)]), 52100 + s);
            for (int k = 0; k < 3; k++)
                host.OnDatagramReceived(BuildMsg0(), ep, 1);
        }

        var src4 = new IPEndPoint(new IPAddress([10, 0, 0, 4]), 52199);
        host.OnDatagramReceived(BuildMsg0(), src4, 1); // 10th global -> allowed
        host.OnDatagramReceived(BuildMsg0(), src4, 1); // 11th global -> dropped (even though src4 only sent 2)

        Assert.Equal(10, transport.Sent.Count);
    }

    [Fact]
    public void HandshakeRateLimiter_SameIpDifferentPorts_SharesHandshakeDiscoveryAndVersionLimits()
    {
        var clock = new FakeClock();
        var limiter = new HandshakeRateLimiter(clock);
        var ip = IPAddress.Parse("192.168.1.50");
        var portA = new IPEndPoint(ip, 50001);
        var portB = new IPEndPoint(ip, 50002);
        var portC = new IPEndPoint(ip, 50003);
        var portD = new IPEndPoint(ip, 50004);

        Assert.True(limiter.AllowHandshake(portA));
        Assert.True(limiter.AllowHandshake(portB));
        Assert.True(limiter.AllowHandshake(portC));
        Assert.False(limiter.AllowHandshake(portD));

        Assert.True(limiter.AllowDiscovery(portA));
        Assert.False(limiter.AllowDiscovery(portB));

        Assert.True(limiter.TryClaimVersionMismatchReply(portA));
        Assert.False(limiter.TryClaimVersionMismatchReply(portB));
    }

    [Fact]
    public void VersionMismatch_InsideHandshake_SurfacesClearErrorAndOneShotReply()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();

        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey),
            "Pixel 9",
            phoneKp.PublicKey,
            clock.UtcNow,
            clock.UtcNow));

        var transport = new RecordingTransport();
        var pad = new FakePad();
        using var host = new SecureLinkHost(
            transport,
            store,
            pad,
            clock,
            new SecureLinkHostOptions { VersionRange = new ProtocolVersionRange(1, 1) });

        string? mismatchMsg = null;
        host.VersionMismatch += msg => mismatchMsg = msg;

        var phoneEp = new IPEndPoint(IPAddress.Loopback, 53001);
        using SecureSession v2Phone = SecureSession.CreateReconnectInitiator(
            phoneKp,
            hostId.PublicKey,
            versionRange: new ProtocolVersionRange(2, 2));

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(v2Phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int len, out _));

        // Send twice from same source -> one-shot ERROR reply only
        host.OnDatagramReceived(buf[..len], phoneEp, 1);
        host.OnDatagramReceived(buf[..len], phoneEp, 1);

        Assert.NotNull(mismatchMsg);
        Assert.Contains("v2..v2", mismatchMsg);
        Assert.Contains("v1..v1", mismatchMsg);
        Assert.Single(transport.Sent);
        Assert.True(FrameReader.TryReadHeader(transport.Sent[0].Data, out FrameHeader errHdr, out ReadOnlySpan<byte> errBody, out _));
        Assert.Equal(MessageType.Error, errHdr.Type);
        Assert.True(FrameReader.TryReadError(errBody, out ErrorPayload err, out _));
        Assert.Equal(ProtocolErrorCode.UnsupportedVersion, err.ErrorCode);
        Assert.Equal((byte)1, err.MinVersion);
        Assert.Equal((byte)1, err.MaxVersion);
    }

    [Fact]
    public void EncryptedStateHotPath_ZeroAllocation()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();

        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey),
            "PerfPhone",
            phoneKp.PublicKey,
            clock.UtcNow,
            clock.UtcNow));

        var transport = new NoAllocTransport();
        var pad = new NoAllocPad();
        using var host = new SecureLinkHost(
            transport,
            store,
            pad,
            clock,
            new SecureLinkHostOptions { AckInterval = TimeSpan.FromMilliseconds(50) });

        var ep = new IPEndPoint(IPAddress.Loopback, 54001);
        using SecureSession phone = SecureSession.CreateReconnectInitiator(phoneKp, hostId.PublicKey, versionRange: ProtocolVersionRange.Current);

        Span<byte> hsBuf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, hsBuf, out int m0Len, out _));
        host.OnDatagramReceived(hsBuf[..m0Len], ep, 1);
        Assert.True(phone.TryReadHandshakeFrame(transport.LastSent, out _, out _));

        byte[] plain = new byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        byte[] enc = new byte[plain.Length + ProtocolConstants.AeadTagSize];
        var state = StatePayload.FromPadState(PadState.Neutral with { Buttons = PadButtons.A }, PadButtons.None, 1000);

        ulong counter = 1;
        for (int i = 0; i < 10_000; i++)
        {
            clock.Advance(TimeSpan.FromTicks(2000));
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, phone.SessionId, counter++);
            Assert.True(FrameWriter.TryWriteState(plain, in hdr, in state, out int pLen));
            Assert.True(phone.Encrypt(plain.AsSpan(0, pLen), enc, out int eLen, out _));
            host.OnDatagramReceived(enc.AsSpan(0, eLen), ep, 1);
        }

        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 500; i++)
        {
            clock.Advance(TimeSpan.FromTicks(2000));
            var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, phone.SessionId, counter++);
            FrameWriter.TryWriteState(plain, in hdr, in state, out int pLen);
            phone.Encrypt(plain.AsSpan(0, pLen), enc, out int eLen, out _);
            host.OnDatagramReceived(enc.AsSpan(0, eLen), ep, 1);
        }
        long after = GC.GetAllocatedBytesForCurrentThread();

        Assert.Equal(0L, after - before);
    }

#if !DEV_INSECURE_LINK
    [Fact]
    public void ReleaseBuild_RefusesHelloAndExcludesDevLinkHost()
    {
        Assert.False(ProtocolConstants.IsDefinedV1Type((MessageType)0x40));
        Assert.False(ProtocolConstants.IsDefinedV1Type((MessageType)0x41));

        Span<byte> buf = stackalloc byte[ProtocolConstants.HeaderSize + 40];
        Assert.True(FrameWriter.TryWriteHeader(buf, new FrameHeader(ProtocolConstants.Version1, (MessageType)0x40, FrameFlags.None, 0, 1), out _));
        Assert.False(FrameReader.TryReadHeader(buf, out _, out _, out ProtocolErrorCode err));
        Assert.Equal(ProtocolErrorCode.UnknownType, err);

        Assembly coreAsm = typeof(SecureLinkHost).Assembly;
        Assert.Null(coreAsm.GetType("PhantomPad.Core.Session.DevLinkHost"));
    }
#endif

    private sealed class RecordingTransport : ITransport
    {
        public List<(byte[] Data, EndPoint Remote)> Sent { get; } = new();
        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, 45821);
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            Sent.Add((frame.ToArray(), remoteEndPoint));
            return frame.Length;
        }
        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
        public void Dispose() { }
    }

    private sealed class NoAllocTransport : ITransport
    {
        private readonly byte[] _last = new byte[ProtocolConstants.MaxFrameSize];
        private int _len;
        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, 45821);
        public ReadOnlySpan<byte> LastSent => _last.AsSpan(0, _len);
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            frame.CopyTo(_last);
            _len = frame.Length;
            return frame.Length;
        }
        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
        public void Dispose() { }
    }

    private sealed class NoAllocPad : IVirtualPad
    {
        public bool IsPlugged { get; private set; }
        public event Action<byte, byte>? Rumble { add { } remove { } }
        public PadResult Plug() { IsPlugged = true; return PadResult.Ok(); }
        public PadResult Submit(in PadState state) => IsPlugged ? PadResult.Ok() : PadResult.Fail(PadError.NotPlugged);
        public void Unplug() => IsPlugged = false;
        public void Dispose() => Unplug();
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
        public bool RevokeDevice(string deviceId)
        {
            int idx = _devices.FindIndex(d => d.DeviceId == deviceId);
            if (idx < 0) return false;
            _devices[idx] = _devices[idx].WithRevoked(true);
            return true;
        }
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
}
