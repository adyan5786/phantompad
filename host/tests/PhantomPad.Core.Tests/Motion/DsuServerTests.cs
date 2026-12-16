using System.Net;
using System.Security.Cryptography;
using PhantomPad.Core.Motion;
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

namespace PhantomPad.Core.Tests.Motion;

public sealed class DsuServerTests
{
    [Fact]
    public void Constructor_NonLoopbackTransport_ThrowsArgumentException()
    {
        using var anyTransport = new StubEndPointTransport(new IPEndPoint(IPAddress.Any, DsuConstants.DefaultPort));
        Assert.Throws<ArgumentException>(() => new DsuServer(anyTransport, SystemClock.Instance));

        using var lanTransport = new StubEndPointTransport(new IPEndPoint(IPAddress.Parse("192.168.1.50"), DsuConstants.DefaultPort));
        Assert.Throws<ArgumentException>(() => new DsuServer(lanTransport, SystemClock.Instance));

        using var ipv6Transport = new StubEndPointTransport(new IPEndPoint(IPAddress.IPv6Loopback, DsuConstants.DefaultPort));
        Assert.Throws<ArgumentException>(() => new DsuServer(ipv6Transport, SystemClock.Instance));

        Assert.Equal((ushort)26760, DsuConstants.DefaultPort);
    }

    [Fact]
    public void NonLoopbackRemoteEndPoint_IsDroppedSilently()
    {
        var transport = new RecordingLoopbackTransport();
        var clock = new FakeClock();
        using var server = new DsuServer(transport, clock);
        using var client = new FakeDsuClient();

        server.OnDatagramReceived(client.BuildVersionRequest(), new IPEndPoint(IPAddress.Parse("192.168.1.10"), 26760), 0);
        Assert.Empty(transport.Sent);
    }

    [Fact]
    public async Task LoopbackUdp_VersionInfoAndDataExchange_WorksWithSecureLinkHost()
    {
        using var dsuTransport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var dsuServer = new DsuServer(dsuTransport, SystemClock.Instance, new DsuServerOptions
        {
            LandscapeRotation = PhoneLandscapeRotation.Rotation90,
            ServerId = 0xCAFEBABEu,
        });
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        Task dsuTask = dsuServer.RunAsync(cts.Token);

        using var client = new FakeDsuClient();
        EndPoint serverEp = dsuServer.LocalEndPoint;

        // 1. Version request
        await client.SendAsync(client.BuildVersionRequest(), serverEp, cts.Token);
        byte[] verResp = await client.ReceiveAsync(cts.Token);
        Assert.True(FakeDsuClient.TryReadVersionResponse(verResp, out uint sid, out ushort maxVer));
        Assert.Equal(0xCAFEBABEu, sid);
        Assert.Equal(DsuConstants.ProtocolVersion, maxVer);

        // 2. Info request while phone session is inactive -> disconnected
        await client.SendAsync(client.BuildInfoRequest(0, 1), serverEp, cts.Token);
        Assert.True(FakeDsuClient.TryReadInfoResponse(await client.ReceiveAsync(cts.Token), out DsuInfoResponse idle0));
        Assert.True(FakeDsuClient.TryReadInfoResponse(await client.ReceiveAsync(cts.Token), out DsuInfoResponse idle1));
        Assert.Equal((byte)0, idle0.Slot);
        Assert.Equal(DsuConstants.SlotStateDisconnected, idle0.SlotState);
        Assert.Equal((byte)1, idle1.Slot);
        Assert.Equal(DsuConstants.SlotStateDisconnected, idle1.SlotState);

        // 3. Connect phone session through SecureLinkHost -> MotionSink -> DsuServer
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();
        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel", phoneKp.PublicKey.ToArray(), DateTimeOffset.UtcNow, DateTimeOffset.UtcNow));

        var hostTransport = new NoOpTransport();
        var pad = new FakePad();
        using var host = new SecureLinkHost(hostTransport, store, pad, SystemClock.Instance, new SecureLinkHostOptions
        {
            MotionSink = dsuServer,
        });

        using SecureSession phone = SecureSession.CreateReconnectInitiator(phoneKp, hostId.PublicKey, versionRange: ProtocolVersionRange.Current);
        byte[] buf = new byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int msg0Len, out _));
        var phoneEp = new IPEndPoint(IPAddress.Loopback, 45999);
        host.OnDatagramReceived(buf.AsSpan(0, msg0Len), phoneEp, 0);
        Assert.True(phone.TryReadHandshakeFrame(hostTransport.LastSent, out _, out _));

        // Send STATE without motion (buttons pressed, MotionFlags=0) -> activates session, does NOT emit DSU data
        ulong counter = 1;
        SendEncryptedState(host, phone, phoneEp, counter++, new StatePayload(
            PadButtons.A, PadButtons.None, 12000, -12000, 0, 0, 200, 0,
            0, 0, 0, 0, 0, 0, MotionFlags: 0, PhoneTimestampUs: 1_000_000));

        // Info request now shows slot 0 connected, slot 1 disconnected
        await client.SendAsync(client.BuildInfoRequest(0, 1), serverEp, cts.Token);
        Assert.True(FakeDsuClient.TryReadInfoResponse(await client.ReceiveAsync(cts.Token), out DsuInfoResponse active0));
        Assert.True(FakeDsuClient.TryReadInfoResponse(await client.ReceiveAsync(cts.Token), out DsuInfoResponse active1));
        Assert.Equal(DsuConstants.SlotStateConnected, active0.SlotState);
        Assert.Equal(DsuConstants.DeviceModelFullGyro, active0.Model);
        Assert.Equal(DsuConstants.ConnectionTypeBluetooth, active0.ConnectionType);
        Assert.Equal(DsuConstants.Slot0Mac.ToArray(), active0.Mac);
        Assert.Equal(DsuConstants.SlotStateDisconnected, active1.SlotState);

        // Subscribe to slot 0 data
        await client.SendAsync(client.BuildDataRequest(DsuConstants.DataFlagSlot, slot: 0), serverEp, cts.Token);
        await Task.Delay(30, cts.Token);

        // Send STATE with MotionFlags=0 while subscribed -> no DSU packet emitted
        SendEncryptedState(host, phone, phoneEp, counter++, new StatePayload(
            PadButtons.B, PadButtons.None, 5000, 5000, 0, 0, 0, 0,
            100, 200, 300, 0, 0, 4096, MotionFlags: 0, PhoneTimestampUs: 2_000_000));

        // Send STATE with MotionFlagValid and buttons/sticks pressed -> DSU packet emits zeroed buttons/sticks + converted motion
        SendEncryptedState(host, phone, phoneEp, counter++, new StatePayload(
            PadButtons.X | PadButtons.Start, PadButtons.None, 32767, -32768, 1000, -1000, 255, 128,
            GyroX: -160, GyroY: -320, GyroZ: 480, AccelX: 0, AccelY: -2048, AccelZ: 4096,
            MotionFlags: ProtocolConstants.MotionFlagValid, PhoneTimestampUs: 987_654_321UL));

        byte[] dataBytes = await client.ReceiveAsync(cts.Token);
        Assert.True(FakeDsuClient.TryReadDataResponse(dataBytes, out DsuDataResponse data));
        Assert.Equal((byte)1, data.IsConnected);
        Assert.Equal(0u, data.PacketNumber);
        Assert.Equal(0u, data.DigitalButtonsAndFlags);
        Assert.Equal((byte)128, data.LeftX);
        Assert.Equal((byte)128, data.LeftY);
        Assert.Equal((byte)128, data.RightX);
        Assert.Equal((byte)128, data.RightY);
        Assert.All(data.AnalogAndTouchBytes, b => Assert.Equal((byte)0, b));
        Assert.Equal(987_654_321UL, data.MotionTimestampUs);
        Assert.Equal(0.5f, data.AccelX, 4);
        Assert.Equal(1.0f, data.AccelY, 4);
        Assert.Equal(0f, data.AccelZ, 4);
        Assert.Equal(20f, data.GyroPitch, 4);
        Assert.Equal(30f, data.GyroYaw, 4);
        Assert.Equal(10f, data.GyroRoll, 4);

        // Send Bye -> slot 0 becomes disconnected again
        SendEncryptedBye(host, phone, phoneEp, counter++);
        await client.SendAsync(client.BuildInfoRequest(0), serverEp, cts.Token);
        Assert.True(FakeDsuClient.TryReadInfoResponse(await client.ReceiveAsync(cts.Token), out DsuInfoResponse afterBye));
        Assert.Equal(DsuConstants.SlotStateDisconnected, afterBye.SlotState);

        cts.Cancel();
        await dsuTask;
    }

    [Fact]
    public void SubscriptionTimeout_ExpiresAfterFiveSecondsOfSilence()
    {
        var transport = new RecordingLoopbackTransport();
        var clock = new FakeClock();
        using var server = new DsuServer(transport, clock);
        using var client = new FakeDsuClient();
        var clientEp = new IPEndPoint(IPAddress.Loopback, 55001);

        server.OnSessionStateChanged(true);
        server.OnDatagramReceived(client.BuildDataRequest(DsuConstants.DataFlagAll), clientEp, 0);

        var sample = new MotionSample(16, 0, 0, 0, 0, 4096, ProtocolConstants.MotionFlagValid, 100);
        clock.Advance(TimeSpan.FromSeconds(4.9));
        server.OnMotionSample(in sample);
        Assert.Single(transport.Sent);

        // Refresh subscription at t=4.9s; should stay active at t=9.8s, then expire at t=10.0s from refresh
        server.OnDatagramReceived(client.BuildDataRequest(DsuConstants.DataFlagMac, 0, DsuConstants.Slot0Mac), clientEp, 0);
        clock.Advance(TimeSpan.FromSeconds(4.9));
        server.OnMotionSample(in sample);
        Assert.Equal(2, transport.Sent.Count);

        clock.Advance(TimeSpan.FromSeconds(0.1));
        server.OnMotionSample(in sample);
        Assert.Equal(2, transport.Sent.Count);
    }

    [Fact]
    public void SendPath_IsZeroAllocation()
    {
        var transport = new NoAllocLoopbackTransport();
        var clock = new FakeClock();
        using var server = new DsuServer(transport, clock);
        using var client = new FakeDsuClient();
        var clientEp = new IPEndPoint(IPAddress.Loopback, 55002);

        server.OnSessionStateChanged(true);
        server.OnDatagramReceived(client.BuildDataRequest(DsuConstants.DataFlagAll), clientEp, 0);
        var sample = new MotionSample(160, -320, 480, 0, 0, 4096, ProtocolConstants.MotionFlagValid, 12345);

        // Warmup
        for (int i = 0; i < 10; i++)
            server.OnMotionSample(in sample);

        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 100; i++)
            server.OnMotionSample(in sample);
        long after = GC.GetAllocatedBytesForCurrentThread();

        Assert.Equal(0L, after - before);
    }

    private static void SendEncryptedState(SecureLinkHost host, SecureSession phone, EndPoint remote, ulong counter, StatePayload state)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize + ProtocolConstants.AeadTagSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, phone.SessionId, counter);
        Assert.True(FrameWriter.TryWriteState(plain, in hdr, in state, out int plainLen));
        Assert.True(phone.Encrypt(plain[..plainLen], enc, out int encLen, out _));
        host.OnDatagramReceived(enc[..encLen], remote, 0);
    }

    private static void SendEncryptedBye(SecureLinkHost host, SecureSession phone, EndPoint remote, ulong counter)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.HeaderSize + ProtocolConstants.ReliablePrefixSize + ProtocolConstants.ByeBodySize];
        Span<byte> enc = stackalloc byte[plain.Length + ProtocolConstants.AeadTagSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, phone.SessionId, counter);
        var rel = new ReliablePrefix(2, 0);
        var bye = new ByePayload(ByeReason.User, ProtocolErrorCode.None);
        Assert.True(FrameWriter.TryWriteBye(plain, in hdr, in bye, rel, out int plainLen));
        Assert.True(phone.Encrypt(plain[..plainLen], enc, out int encLen, out _));
        host.OnDatagramReceived(enc[..encLen], remote, 0);
    }

    private sealed class StubEndPointTransport(EndPoint localEndPoint) : ITransport
    {
        public EndPoint LocalEndPoint { get; } = localEndPoint;
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint) => frame.Length;
        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
        public void Dispose() { }
    }

    private sealed class RecordingLoopbackTransport : ITransport
    {
        public List<(byte[] Data, EndPoint Remote)> Sent { get; } = [];
        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, DsuConstants.DefaultPort);
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            Sent.Add((frame.ToArray(), remoteEndPoint));
            return frame.Length;
        }
        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
        public void Dispose() { }
    }

    private sealed class NoAllocLoopbackTransport : ITransport
    {
        private readonly byte[] _last = new byte[DsuConstants.DataResponseSize];
        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, DsuConstants.DefaultPort);
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            frame.CopyTo(_last);
            return frame.Length;
        }
        public Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken cancellationToken = default) => Task.CompletedTask;
        public void Dispose() { }
    }

    private sealed class NoOpTransport : ITransport
    {
        private readonly byte[] _last = new byte[ProtocolConstants.MaxFrameSize];
        private int _len;
        public EndPoint LocalEndPoint { get; } = new IPEndPoint(IPAddress.Loopback, ProtocolConstants.DefaultUdpPort);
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

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly HostIdentityKeyPair _identity = CreateIdentity();
        private readonly List<TrustedDeviceRecord> _devices = [];

        private static HostIdentityKeyPair CreateIdentity()
        {
            using KeyPair kp = SecureSession.GenerateStaticKeyPair();
            return new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
        }

        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => _devices;
        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record) { record = null; return false; }
        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            foreach (TrustedDeviceRecord candidate in _devices)
            {
                if (candidate.PublicKey.AsSpan().SequenceEqual(publicKey))
                {
                    record = candidate;
                    return true;
                }
            }
            record = null;
            return false;
        }
        public void SaveDevice(TrustedDeviceRecord record) => _devices.Add(record);
        public bool RevokeDevice(string deviceId) => false;
        public bool ForgetDevice(string deviceId) => false;
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) { }
        public HostIdentityKeyPair GetOrCreateHostIdentity() => _identity;
        public bool DeleteHostIdentity() => false;
    }
}
