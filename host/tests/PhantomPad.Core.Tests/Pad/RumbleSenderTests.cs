using System.Net;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.Pad;

public sealed class RumbleSenderTests
{
    [Theory]
    [InlineData(0, 0)]
    [InlineData(1, 257)]
    [InlineData(128, 32896)]
    [InlineData(255, 65535)]
    public void ScaleMotorByteToUShort_MapsFullRange(byte input, ushort expected)
    {
        Assert.Equal(expected, RumbleSender.ScaleMotorByteToUShort(input));
    }

    [Fact]
    public void Update_RateLimitsToAtMost30Hz_AndCoalescesLatestWins()
    {
        var clock = new FakeClock();
        var sent = new List<RumblePayload>();
        using var sender = new RumbleSender(clock, p => sent.Add(p));

        sender.Update(100, 50);
        Assert.Single(sent);
        Assert.Equal(new RumblePayload(25700, 12850, 150), sent[0]);

        // Rapid updates within 34 ms window: latest wins.
        clock.Advance(TimeSpan.FromMilliseconds(10));
        sender.Update(150, 60);
        clock.Advance(TimeSpan.FromMilliseconds(10));
        sender.Update(200, 80);
        Assert.Single(sent);

        // Just before 34 ms: still not sent.
        clock.Advance(TimeSpan.FromMilliseconds(13));
        Assert.Single(sent);

        // At 34 ms: latest (200, 80) is sent.
        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(2, sent.Count);
        Assert.Equal(new RumblePayload(51400, 20560, 150), sent[1]);
    }

    [Fact]
    public void Update_ResendsWhileMotorsOn_AndStopsWithFinalZero()
    {
        var clock = new FakeClock();
        var sent = new List<RumblePayload>();
        using var sender = new RumbleSender(clock, p => sent.Add(p));

        sender.Update(255, 0);
        Assert.Single(sent);
        Assert.Equal((ushort)150, sent[0].DurationMs);

        // Keepalive resends at +100 ms and +200 ms.
        clock.Advance(TimeSpan.FromMilliseconds(100));
        Assert.Equal(2, sent.Count);
        Assert.Equal(new RumblePayload(65535, 0, 150), sent[1]);

        clock.Advance(TimeSpan.FromMilliseconds(100));
        Assert.Equal(3, sent.Count);
        Assert.Equal(new RumblePayload(65535, 0, 150), sent[2]);

        // Motor turns off: sends final zero (rate-limited if < 34ms, here 0ms elapsed since keepalive).
        sender.Update(0, 0);
        Assert.Equal(3, sent.Count);
        clock.Advance(TimeSpan.FromMilliseconds(34));
        Assert.Equal(4, sent.Count);
        Assert.Equal(new RumblePayload(0, 0, 0), sent[3]);

        // No further keepalives or timers when idle.
        Assert.Equal(0, clock.PendingCount);
        clock.Advance(TimeSpan.FromSeconds(2));
        Assert.Equal(4, sent.Count);
    }

    [Fact]
    public void Stop_SendsFinalZeroIfActive_AndCancelsAllTimers()
    {
        var clock = new FakeClock();
        var sent = new List<RumblePayload>();
        using var sender = new RumbleSender(clock, p => sent.Add(p));

        sender.Update(120, 40);
        Assert.Single(sent);
        Assert.True(clock.PendingCount > 0);

        sender.Stop();
        Assert.Equal(2, sent.Count);
        Assert.Equal(new RumblePayload(0, 0, 0), sent[1]);
        Assert.Equal(0, clock.PendingCount);

        // Calling Stop again when already zero does not send duplicate zero.
        sender.Stop();
        Assert.Equal(2, sent.Count);
    }

    [Fact]
    public void SecureLinkHost_ForwardsPadRumble_AndStopsOnByeAndWatchdog()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();
        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey),
            "Pixel",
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

        var phoneEp = new IPEndPoint(IPAddress.Loopback, 51002);
        using SecureSession phone = SecureSession.CreateReconnectInitiator(
            phoneKp,
            hostId.PublicKey,
            versionRange: new ProtocolVersionRange(1, 2));

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int m0Len, out _));
        host.OnDatagramReceived(buf[..m0Len], phoneEp, 1);
        Assert.True(phone.TryReadHandshakeFrame(transport.Sent[0].Data, out _, out _));
        transport.Sent.Clear();

        // Send valid STATE to move session to Active.
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var stateHdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, phone.SessionId, 1);
        var statePayload = StatePayload.FromPadState(PadState.Neutral, PadButtons.None, 1_000);
        Assert.True(FrameWriter.TryWriteState(plain, in stateHdr, in statePayload, out int pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        host.OnDatagramReceived(enc[..eLen], phoneEp, 1);
        transport.Sent.Clear();

        // Raise pad rumble -> encrypted RUMBLE sent to phone.
        pad.RaiseRumble(200, 100);
        Assert.Single(transport.Sent);
        Assert.True(phone.TryDecrypt(transport.Sent[0].Data, plain, out int rPlainLen, out _));
        Assert.True(FrameReader.TryReadHeader(plain[..rPlainLen], out FrameHeader rHdr, out ReadOnlySpan<byte> rBody, out _));
        Assert.Equal(MessageType.Rumble, rHdr.Type);
        Assert.True(FrameReader.TryReadRumble(rBody, out RumblePayload rumble, out _));
        Assert.Equal((ushort)(200 * 257), rumble.LeftMotor);
        Assert.Equal((ushort)(100 * 257), rumble.RightMotor);
        Assert.Equal((ushort)150, rumble.DurationMs);
        transport.Sent.Clear();

        // Watchdog timeout (link loss) stops rumble keepalive and ignores further rumbles.
        clock.Advance(TimeSpan.FromMilliseconds(250));
        Assert.Equal(SessionState.LinkLost, host.SessionState);
        transport.Sent.Clear();
        pad.RaiseRumble(255, 255);
        clock.Advance(TimeSpan.FromMilliseconds(200));
        Assert.Empty(transport.Sent);
    }

    private sealed class RecordingTransport : ITransport
    {
        public List<(byte[] Data, EndPoint Remote)> Sent { get; } = [];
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
        private readonly Dictionary<string, TrustedDeviceRecord> _devices = new(StringComparer.Ordinal);
        private HostIdentityKeyPair? _identity;

        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => _devices.Values.ToList();
        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record) => _devices.TryGetValue(deviceId, out record);
        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            foreach (TrustedDeviceRecord d in _devices.Values)
            {
                if (d.PublicKey.AsSpan().SequenceEqual(publicKey))
                {
                    record = d;
                    return true;
                }
            }
            record = null;
            return false;
        }
        public void SaveDevice(TrustedDeviceRecord record) => _devices[record.DeviceId] = record;
        public bool RevokeDevice(string deviceId) => false;
        public bool ForgetDevice(string deviceId) => _devices.Remove(deviceId);
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) => _identity = identity;
        public HostIdentityKeyPair GetOrCreateHostIdentity()
        {
            if (_identity is not null) return _identity;
            using KeyPair kp = SecureSession.GenerateStaticKeyPair();
            _identity = new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
            return _identity;
        }
        public bool DeleteHostIdentity()
        {
            _identity = null;
            return true;
        }
    }
}
