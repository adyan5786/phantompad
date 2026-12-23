using System.Net;
using System.Security.Cryptography;
using PhantomPad.Core.Discovery;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Pad;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.Discovery;

public sealed class DiscoveryResponderTests
{
    [Fact]
    public void UnarmedHost_DropsDiscoveryRequestSilently()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var limiter = new HandshakeRateLimiter(clock);
        var responder = new DiscoveryResponder(transport, store, limiter, "Gaming-PC", armed: false);

        byte[] req = BuildDiscoverReq(0x11223344);
        Assert.True(FrameReader.TryReadHeader(req, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _));

        bool replied = responder.HandleDiscoverReq(in hdr, payload, new IPEndPoint(IPAddress.Loopback, 50001), isBusy: false);

        Assert.False(replied);
        Assert.Empty(transport.Sent);
    }

    [Theory]
    [InlineData(25)]
    [InlineData(50)]
    [InlineData(108)]
    public void ArmedHost_DropsShortRequest_Below109Bytes(int shortFrameBytes)
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var limiter = new HandshakeRateLimiter(clock);
        var responder = new DiscoveryResponder(transport, store, limiter, "Gaming-PC", armed: true);

        byte[] shortFrame = new byte[shortFrameBytes];
        Assert.True(FrameWriter.TryWriteHeader(shortFrame, new FrameHeader(1, MessageType.DiscoverReq, FrameFlags.None, 0, 0), out _));
        shortFrame[17] = 1;
        shortFrame[18] = 1;

        Assert.True(FrameReader.TryReadHeader(shortFrame, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _));
        bool replied = responder.HandleDiscoverReq(in hdr, payload, new IPEndPoint(IPAddress.Loopback, 50002), isBusy: false);

        Assert.False(replied);
        Assert.Empty(transport.Sent);
    }

    [Fact]
    public void ArmedHost_NoAmplification_ReplyNeverExceedsRequest_EvenWithMax64ByteName()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var limiter = new HandshakeRateLimiter(clock);
        string maxName = new string('A', ProtocolConstants.MaxHostNameBytes);
        var responder = new DiscoveryResponder(transport, store, limiter, maxName, armed: true);

        byte[] req = BuildDiscoverReq(0xAABBCCDD);
        Assert.Equal(ProtocolConstants.DiscoverReqMinFrameSize, req.Length);
        Assert.True(FrameReader.TryReadHeader(req, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _));

        bool replied = responder.HandleDiscoverReq(in hdr, payload, new IPEndPoint(IPAddress.Loopback, 50003), isBusy: false);

        Assert.True(replied);
        Assert.Single(transport.Sent);
        Assert.True(transport.Sent[0].Data.Length <= req.Length);
        Assert.Equal(ProtocolConstants.DiscoverRespMaxFrameSize, transport.Sent[0].Data.Length);
    }

    [Fact]
    public void ArmedHost_RepliesWithHostIdHashPortTransportsAndProtocolRange()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair identity = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var limiter = new HandshakeRateLimiter(clock);
        var versionRange = new ProtocolVersionRange(1, 2);
        var caps = ProtocolCapabilities.Encrypt | ProtocolCapabilities.Rumble | ProtocolCapabilities.TransportUdp;
        var responder = new DiscoveryResponder(
            transport,
            store,
            limiter,
            hostName: "LivingRoom-PC",
            udpPort: 45999,
            versionRange: versionRange,
            capabilities: caps,
            armed: true);

        byte[] req = BuildDiscoverReq(0xDEAD1234, minVer: 1, maxVer: 1);
        Assert.True(FrameReader.TryReadHeader(req, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _));

        bool replied = responder.HandleDiscoverReq(in hdr, payload, new IPEndPoint(IPAddress.Loopback, 50004), isBusy: true);

        Assert.True(replied);
        Assert.Single(transport.Sent);
        byte[] respFrame = transport.Sent[0].Data;
        Assert.True(respFrame.Length <= req.Length);
        Assert.True(FrameReader.TryReadHeader(respFrame, out FrameHeader respHdr, out ReadOnlySpan<byte> respPayload, out _));
        Assert.Equal(MessageType.DiscoverResp, respHdr.Type);
        Assert.True(FrameReader.TryReadDiscoverResp(respPayload, out DiscoverRespPayload resp, out _));

        Bytes16 expectedHash = DiscoveryResponder.ComputeHostIdHash(identity.PublicKey);
        Assert.Equal(expectedHash, resp.HostId);
        Assert.Equal((byte)1, resp.MinVersion);
        Assert.Equal((byte)2, resp.MaxVersion);
        Assert.Equal((ushort)45999, resp.UdpPort);
        Assert.Equal(0xDEAD1234u, resp.EchoedProbeTag);
        Assert.Equal(caps, resp.Capabilities);
        Assert.True(resp.Busy);
        Assert.Equal("LivingRoom-PC", resp.HostName);
    }

    [Fact]
    public void RateLimit_EnforcesPerSource1PerSec_AndGlobal10PerSec()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var limiter = new HandshakeRateLimiter(clock);
        var responder = new DiscoveryResponder(transport, store, limiter, "Gaming-PC", armed: true);

        byte[] req = BuildDiscoverReq(0x01020304);
        Assert.True(FrameReader.TryReadHeader(req, out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _));

        var srcA = new IPEndPoint(IPAddress.Parse("192.168.1.10"), 51001);
        Assert.True(responder.HandleDiscoverReq(in hdr, payload, srcA, isBusy: false));
        Assert.False(responder.HandleDiscoverReq(in hdr, payload, srcA, isBusy: false));
        Assert.Single(transport.Sent);

        clock.Advance(TimeSpan.FromSeconds(1));
        transport.Sent.Clear();

        for (int i = 0; i < 10; i++)
        {
            var ep = new IPEndPoint(IPAddress.Parse($"192.168.1.{20 + i}"), 51000 + i);
            Assert.True(responder.HandleDiscoverReq(in hdr, payload, ep, isBusy: false));
        }

        var extra = new IPEndPoint(IPAddress.Parse("192.168.1.99"), 51999);
        Assert.False(responder.HandleDiscoverReq(in hdr, payload, extra, isBusy: false));
        Assert.Equal(10, transport.Sent.Count);
    }

    [Fact]
    public void SecureLinkHost_And_PairingHost_RespectArmedState()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var pad = new FakePad();

        using var secureHost = new SecureLinkHost(transport, store, pad, clock, new SecureLinkHostOptions { HostName = "TestHost" });
        byte[] req = BuildDiscoverReq(0x55667788);
        var ep = new IPEndPoint(IPAddress.Loopback, 52001);

        secureHost.OnDatagramReceived(req, ep, 1);
        Assert.Empty(transport.Sent);

        secureHost.DiscoveryArmed = true;
        secureHost.OnDatagramReceived(req, ep, 1);
        Assert.Single(transport.Sent);

        transport.Sent.Clear();
        clock.Advance(TimeSpan.FromSeconds(1));

        using var window = new PairingWindow(clock);
        using var pairingHost = new PairingHost(transport, store, window, clock, "PairHost");

        pairingHost.OnDatagramReceived(req, ep, 1);
        Assert.Empty(transport.Sent);

        window.Open();
        pairingHost.OnDatagramReceived(req, ep, 1);
        Assert.Single(transport.Sent);
    }

    [Fact]
    public void SecureLinkHost_DiscoveryVersionMismatch_RaisesEventOncePerSource()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var pad = new FakePad();

        using var host = new SecureLinkHost(transport, store, pad, clock, new SecureLinkHostOptions
        {
            HostName = "TestHost",
            DiscoveryArmed = true,
        });

        int eventCount = 0;
        host.VersionMismatch += _ => eventCount++;

        byte[] req = BuildDiscoverReq(0x55667788, minVer: 99, maxVer: 99);
        var srcA = new IPEndPoint(IPAddress.Parse("192.168.1.40"), 52010);
        var srcB = new IPEndPoint(IPAddress.Parse("192.168.1.41"), 52011);

        host.OnDatagramReceived(req, srcA, 1);
        host.OnDatagramReceived(req, srcA, 1);
        host.OnDatagramReceived(req, srcA, 1);

        Assert.Equal(1, eventCount);
        Assert.Single(transport.Sent);

        host.OnDatagramReceived(req, srcB, 1);
        Assert.Equal(2, eventCount);
        Assert.Equal(2, transport.Sent.Count);
    }

    private static byte[] BuildDiscoverReq(uint probeTag, byte minVer = 1, byte maxVer = 1)
    {
        byte[] buf = new byte[ProtocolConstants.DiscoverReqMinFrameSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.DiscoverReq, FrameFlags.None, 0, 0);
        var req = new DiscoverReqPayload(minVer, maxVer, 0, probeTag);
        Assert.True(FrameWriter.TryWriteDiscoverReq(buf, in hdr, in req, out int written));
        return buf[..written];
    }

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

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly List<TrustedDeviceRecord> _devices = new();
        private HostIdentityKeyPair? _identity;
        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => _devices;
        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record)
        {
            record = _devices.FirstOrDefault(d => d.DeviceId == deviceId);
            return record is not null;
        }
        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            record = null;
            return false;
        }
        public void SaveDevice(TrustedDeviceRecord record) => _devices.Add(record);
        public bool RevokeDevice(string deviceId) => false;
        public bool ForgetDevice(string deviceId) => false;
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
