using System.Net;
using PhantomPad.Core.Discovery;
using PhantomPad.Core.Pad;
using PhantomPad.Core.PcInput;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Pad;
using PhantomPad.Core.Tests.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using Torann;
using Xunit;

namespace PhantomPad.Core.Tests.PcInput;

public sealed class PcInputTests
{
    [Theory]
    [InlineData(PcKeyCode.A, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.Z, KeyboardModifiers.Shift, true)]
    [InlineData(PcKeyCode.Digit5, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.F1, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.F12, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.Escape, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.Enter, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.Tab, KeyboardModifiers.Alt, true)]
    [InlineData(PcKeyCode.Space, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.ArrowUp, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.VolumeMute, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.MediaPlayPause, KeyboardModifiers.None, true)]
    [InlineData(PcKeyCode.None, KeyboardModifiers.None, false)]
    [InlineData((PcKeyCode)0xFFFF, KeyboardModifiers.None, false)]
    [InlineData(PcKeyCode.CapsLock, KeyboardModifiers.None, false)]
    [InlineData(PcKeyCode.PrintScreen, KeyboardModifiers.None, false)]
    [InlineData(PcKeyCode.Slash, KeyboardModifiers.None, false)]
    [InlineData(PcKeyCode.Delete, KeyboardModifiers.Ctrl | KeyboardModifiers.Alt, false)]
    [InlineData(PcKeyCode.L, KeyboardModifiers.Win, false)]
    [InlineData(PcKeyCode.R, KeyboardModifiers.Win, false)]
    [InlineData(PcKeyCode.X, KeyboardModifiers.Win, false)]
    [InlineData(PcKeyCode.Tab, KeyboardModifiers.Win, false)]
    [InlineData(PcKeyCode.F4, KeyboardModifiers.Alt, false)]
    [InlineData(PcKeyCode.Escape, KeyboardModifiers.Ctrl, false)]
    [InlineData(PcKeyCode.Escape, KeyboardModifiers.Ctrl | KeyboardModifiers.Shift, false)]
    [InlineData(PcKeyCode.MetaLeft, KeyboardModifiers.None, false)]
    [InlineData(PcKeyCode.MetaRight, KeyboardModifiers.None, false)]
    public void Policy_EnforcesAllowlistAndBlocksDangerousCombos(PcKeyCode key, KeyboardModifiers mods, bool expected)
    {
        var payload = new KeyboardPayload(KeyboardAction.Tap, key, mods);
        Assert.Equal(expected, PcInputPolicy.IsAllowed(in payload));
    }

    [Fact]
    public void Router_BlocksDangerousComboFormedByHeldModifiers_AndReleasesAll()
    {
        var sink = new RecordingPcInputSink();
        var router = new PcInputRouter(sink);

        Assert.True(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.ControlLeft, KeyboardModifiers.None)));
        Assert.True(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.AltLeft, KeyboardModifiers.None)));
        Assert.False(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.Delete, KeyboardModifiers.None)));
        Assert.Equal(2, router.HeldKeyCount);

        Assert.True(router.ApplyMouse(new MousePayload(10, -5, 120, 0, MouseButtons.Left | MouseButtons.Right)));
        Assert.Equal(MouseButtons.Left | MouseButtons.Right, router.HeldMouseButtons);

        router.ReleaseAll();
        Assert.Equal(0, router.HeldKeyCount);
        Assert.Equal(MouseButtons.None, router.HeldMouseButtons);
        Assert.Equal(1, sink.ReleaseAllCalls);
    }

    [Fact]
    public void Router_AllowsReleasingPreviouslyHeldKeyEvenWithBlockedComboModifier()
    {
        var sink = new RecordingPcInputSink();
        var router = new PcInputRouter(sink);

        Assert.True(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.L, KeyboardModifiers.None)));
        Assert.True(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.MetaLeft, KeyboardModifiers.None)));
        Assert.True(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Up, PcKeyCode.L, KeyboardModifiers.Win)));
        Assert.Equal(1, router.HeldKeyCount);
    }

    [Fact]
    public void Router_DropsInFlightDownAfterReleaseAllOrDisable_AndRejectsStandaloneMetaTap()
    {
        var sink = new RecordingPcInputSink();
        var router = new PcInputRouter(sink);

        long epochBeforeRelease = router.Epoch;
        router.ReleaseAll();
        Assert.False(router.ApplyKeyboard(
            new KeyboardPayload(KeyboardAction.Down, PcKeyCode.W, KeyboardModifiers.None),
            epochBeforeRelease));
        Assert.Equal(0, router.HeldKeyCount);
        Assert.Empty(sink.KeyboardEvents);

        Assert.False(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Tap, PcKeyCode.MetaLeft, KeyboardModifiers.None)));
        Assert.False(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Tap, PcKeyCode.MetaRight, KeyboardModifiers.None)));
        Assert.True(router.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Tap, PcKeyCode.Tab, KeyboardModifiers.Alt)));

        long epochBeforeDisable = router.Epoch;
        router.SetEnabled(false);
        Assert.False(router.ApplyKeyboard(
            new KeyboardPayload(KeyboardAction.Down, PcKeyCode.A, KeyboardModifiers.None),
            epochBeforeDisable));
        Assert.False(router.ApplyMouse(new MousePayload(1, 2, 0, 0, MouseButtons.Left), frameCounter: 5));
        Assert.Single(sink.KeyboardEvents);
        Assert.Empty(sink.MouseEvents);
    }

    [Fact]
    public void Router_DropsReorderedMouseFrames_AndResetsCounterOnReleaseAllAndDisable()
    {
        var sink = new RecordingPcInputSink();
        var router = new PcInputRouter(sink);

        Assert.True(router.ApplyMouse(new MousePayload(1, 0, 0, 0, MouseButtons.Left), frameCounter: 10));
        Assert.False(router.ApplyMouse(new MousePayload(2, 0, 0, 0, MouseButtons.None), frameCounter: 10));
        Assert.False(router.ApplyMouse(new MousePayload(3, 0, 0, 0, MouseButtons.None), frameCounter: 9));
        Assert.True(router.ApplyMouse(new MousePayload(4, 0, 0, 0, MouseButtons.Right), frameCounter: 11));
        Assert.Equal(2, sink.MouseEvents.Count);
        Assert.Equal(MouseButtons.Right, router.HeldMouseButtons);

        router.ReleaseAll();
        Assert.True(router.ApplyMouse(new MousePayload(5, 0, 0, 0, MouseButtons.Left), frameCounter: 1));
        Assert.Equal(3, sink.MouseEvents.Count);

        router.SetEnabled(false);
        router.SetEnabled(true);
        Assert.True(router.ApplyMouse(new MousePayload(6, 0, 0, 0, MouseButtons.None), frameCounter: 1));
        Assert.Equal(4, sink.MouseEvents.Count);
    }

    [Fact]
    public void SecureLinkHost_DropsKeyboardAndMouseWhenSessionNotActive()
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
        var sink = new RecordingPcInputSink();
        using var host = new SecureLinkHost(
            transport,
            store,
            pad,
            clock,
            new SecureLinkHostOptions
            {
                HostName = "TestPC",
                AckInterval = TimeSpan.Zero,
                PcInputSink = sink,
                PcInputEnabled = true,
            });

        var phoneEp = new IPEndPoint(IPAddress.Loopback, 52002);
        using SecureSession phone = SecureSession.CreateReconnectInitiator(
            phoneKp,
            hostId.PublicKey,
            versionRange: ProtocolVersionRange.Current);

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int m0Len, out _));
        host.OnDatagramReceived(buf[..m0Len], phoneEp, 1);
        Assert.True(phone.TryReadHandshakeFrame(transport.Sent[0].Data, out _, out _));

        // Still Handshaking (not Active yet): KEYBOARD and MOUSE must be dropped.
        Assert.Equal(SessionState.Handshaking, host.SessionState);
        SendKeyboard(phone, host, phoneEp, counter: 1, msgId: 1, new KeyboardPayload(KeyboardAction.Down, PcKeyCode.W, KeyboardModifiers.None));
        SendMouse(phone, host, phoneEp, counter: 2, new MousePayload(5, 5, 0, 0, MouseButtons.Left));
        Assert.Empty(sink.KeyboardEvents);
        Assert.Empty(sink.MouseEvents);

        // First STATE transitions to Active; now KEYBOARD and MOUSE are applied.
        SendState(phone, host, phoneEp, counter: 3);
        Assert.Equal(SessionState.Active, host.SessionState);
        SendKeyboard(phone, host, phoneEp, counter: 4, msgId: 2, new KeyboardPayload(KeyboardAction.Down, PcKeyCode.W, KeyboardModifiers.None));
        SendMouse(phone, host, phoneEp, counter: 5, new MousePayload(5, 5, 0, 0, MouseButtons.Left));
        Assert.Single(sink.KeyboardEvents);
        Assert.Single(sink.MouseEvents);
    }

    [Fact]
    public void SecureLinkHost_GatesKeyboardAndMouse_SendsConfig_AndReleasesAllOnToggleOffAndDisconnect()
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
        var sink = new RecordingPcInputSink();
        using var host = new SecureLinkHost(
            transport,
            store,
            pad,
            clock,
            new SecureLinkHostOptions
            {
                HostName = "TestPC",
                AckInterval = TimeSpan.Zero,
                PcInputSink = sink,
                PcInputEnabled = false,
            });

        var phoneEp = new IPEndPoint(IPAddress.Loopback, 52001);
        using SecureSession phone = SecureSession.CreateReconnectInitiator(
            phoneKp,
            hostId.PublicKey,
            versionRange: ProtocolVersionRange.Current);

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int m0Len, out _));
        host.OnDatagramReceived(buf[..m0Len], phoneEp, 1);
        Assert.Single(transport.Sent);
        Assert.True(phone.TryReadHandshakeFrame(transport.Sent[0].Data, out _, out _));
        transport.Sent.Clear();

        // First encrypted frame (STATE) triggers initial CONFIG with PcInput OFF
        SendState(phone, host, phoneEp, counter: 1);
        ConfigPayload initialConfig = FindLastConfig(phone, transport);
        Assert.Equal(ConfigFeatures.None, initialConfig.ActiveFeatures & ConfigFeatures.PcInput);
        transport.Sent.Clear();

        // While disabled: 0x03 KEYBOARD and 0x04 MOUSE are dropped (KEYBOARD is still ACKed)
        SendKeyboard(phone, host, phoneEp, counter: 2, msgId: 1, new KeyboardPayload(KeyboardAction.Down, PcKeyCode.A, KeyboardModifiers.None));
        SendMouse(phone, host, phoneEp, counter: 3, new MousePayload(5, 6, 0, 0, MouseButtons.Left));
        Assert.Empty(sink.KeyboardEvents);
        Assert.Empty(sink.MouseEvents);
        Assert.True(HasAckForMsgId(phone, transport, 1));
        transport.Sent.Clear();

        // Toggle ON -> sends CONFIG with FeaturePcInput
        host.SetPcInputEnabled(true);
        ConfigPayload enabledConfig = FindLastConfig(phone, transport);
        Assert.Equal(ConfigFeatures.PcInput, enabledConfig.ActiveFeatures & ConfigFeatures.PcInput);
        transport.Sent.Clear();

        // Enabled: KEYBOARD and MOUSE are routed
        SendKeyboard(phone, host, phoneEp, counter: 4, msgId: 2, new KeyboardPayload(KeyboardAction.Down, PcKeyCode.W, KeyboardModifiers.None));
        SendMouse(phone, host, phoneEp, counter: 5, new MousePayload(12, -3, 120, 0, MouseButtons.Left));
        Assert.Single(sink.KeyboardEvents);
        Assert.Equal(PcKeyCode.W, sink.KeyboardEvents[0].KeyCode);
        Assert.Single(sink.MouseEvents);
        Assert.Equal(MouseButtons.Left, sink.MouseEvents[0].Buttons);

        // Dangerous combo blocked even when enabled
        SendKeyboard(phone, host, phoneEp, counter: 6, msgId: 3, new KeyboardPayload(KeyboardAction.Tap, PcKeyCode.F4, KeyboardModifiers.Alt));
        Assert.Single(sink.KeyboardEvents);

        // Toggle OFF -> ReleaseAll() + CONFIG without FeaturePcInput
        transport.Sent.Clear();
        int releasesBeforeToggleOff = sink.ReleaseAllCalls;
        host.SetPcInputEnabled(false);
        Assert.Equal(releasesBeforeToggleOff + 1, sink.ReleaseAllCalls);
        ConfigPayload disabledConfig = FindLastConfig(phone, transport);
        Assert.Equal(ConfigFeatures.None, disabledConfig.ActiveFeatures & ConfigFeatures.PcInput);

        // Re-enable, press key, send BYE -> ReleaseAll() called again
        host.SetPcInputEnabled(true);
        SendKeyboard(phone, host, phoneEp, counter: 7, msgId: 4, new KeyboardPayload(KeyboardAction.Down, PcKeyCode.Space, KeyboardModifiers.None));
        int releasesBeforeBye = sink.ReleaseAllCalls;
        SendBye(phone, host, phoneEp, counter: 8, msgId: 5);
        Assert.Equal(releasesBeforeBye + 1, sink.ReleaseAllCalls);
    }

    [Fact]
    public void SecureLinkHost_InterleavedStateAndMouse_ReportsZeroRxLost_AndNeverSetsGuideOnNeutral()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostId = store.GetOrCreateHostIdentity();
        using KeyPair phoneKp = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            Convert.ToHexString(phoneKp.PublicKey),
            "S21 FE",
            phoneKp.PublicKey,
            clock.UtcNow,
            clock.UtcNow));

        var transport = new RecordingTransport();
        var pad = new FakePad();
        var sink = new RecordingPcInputSink();
        using var host = new SecureLinkHost(
            transport,
            store,
            pad,
            clock,
            new SecureLinkHostOptions
            {
                HostName = "TestPC",
                AckInterval = TimeSpan.Zero,
                PcInputSink = sink,
                PcInputEnabled = true,
            });

        var phoneEp = new IPEndPoint(IPAddress.Loopback, 52002);
        using SecureSession phone = SecureSession.CreateReconnectInitiator(
            phoneKp,
            hostId.PublicKey,
            versionRange: ProtocolVersionRange.Current);

        Span<byte> buf = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phone.TryWriteHandshakeFrame(new ReliablePrefix(1, 0), 1, buf, out int m0Len, out _));
        host.OnDatagramReceived(buf[..m0Len], phoneEp, 1);
        Assert.True(phone.TryReadHandshakeFrame(transport.Sent[0].Data, out _, out _));

        SendState(phone, host, phoneEp, counter: 1);
        Assert.NotEmpty(pad.Submissions);
        Assert.Equal(0, (int)(pad.Submissions[^1].Buttons & PadButtons.Guide));

        SendMouse(phone, host, phoneEp, counter: 2, new MousePayload(4, 0, 0, 0, MouseButtons.None));
        SendMouse(phone, host, phoneEp, counter: 3, new MousePayload(4, 0, 0, 0, MouseButtons.None));
        SendState(phone, host, phoneEp, counter: 4);
        SendMouse(phone, host, phoneEp, counter: 5, new MousePayload(0, 3, 0, 0, MouseButtons.None));
        SendKeyboard(phone, host, phoneEp, counter: 6, msgId: 1, new KeyboardPayload(KeyboardAction.Down, PcKeyCode.VolumeUp, KeyboardModifiers.None));
        SendState(phone, host, phoneEp, counter: 7);

        var stats = host.TakeStatsSample();
        Assert.Equal(0u, stats.RxLost);
        Assert.Single(sink.KeyboardEvents);
        Assert.Equal(PcKeyCode.VolumeUp, sink.KeyboardEvents[0].KeyCode);
        Assert.Equal(3, sink.MouseEvents.Count);
        Assert.Equal(0, (int)(pad.Submissions[^1].Buttons & PadButtons.Guide));
    }

    [Fact]
    public void DiscoveryResponder_AdvertisesCapPcInput()
    {
        var clock = new FakeClock();
        var store = new InMemoryTrustedStore();
        _ = store.GetOrCreateHostIdentity();
        var transport = new RecordingTransport();
        var responder = new DiscoveryResponder(transport, store, new HandshakeRateLimiter(clock), "TestPC", armed: true);

        Assert.True((responder.Capabilities & ProtocolCapabilities.PcInput) != 0);
    }

    private static void SendState(SecureSession phone, SecureLinkHost host, EndPoint ep, ulong counter)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, phone.SessionId, counter);
        var payload = StatePayload.FromPadState(PadState.Neutral, PadButtons.None, 1000);
        Assert.True(FrameWriter.TryWriteState(plain, in hdr, in payload, out int pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        host.OnDatagramReceived(enc[..eLen], ep, 1);
    }

    private static void SendKeyboard(SecureSession phone, SecureLinkHost host, EndPoint ep, ulong counter, ushort msgId, KeyboardPayload kb)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Keyboard, FrameFlags.Reliable, phone.SessionId, counter);
        Assert.True(FrameWriter.TryWriteKeyboard(plain, in hdr, new ReliablePrefix(msgId, 0), in kb, out int pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        host.OnDatagramReceived(enc[..eLen], ep, 1);
    }

    private static void SendMouse(SecureSession phone, SecureLinkHost host, EndPoint ep, ulong counter, MousePayload mouse)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Mouse, FrameFlags.None, phone.SessionId, counter);
        Assert.True(FrameWriter.TryWriteMouse(plain, in hdr, in mouse, out int pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        host.OnDatagramReceived(enc[..eLen], ep, 1);
    }

    private static void SendBye(SecureSession phone, SecureLinkHost host, EndPoint ep, ulong counter, ushort msgId)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        Span<byte> enc = stackalloc byte[ProtocolConstants.MaxFrameSize];
        var hdr = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.Reliable, phone.SessionId, counter);
        Assert.True(FrameWriter.TryWriteBye(plain, in hdr, new ByePayload(ByeReason.User, ProtocolErrorCode.None), new ReliablePrefix(msgId, 0), out int pLen));
        Assert.True(phone.Encrypt(plain[..pLen], enc, out int eLen, out _));
        host.OnDatagramReceived(enc[..eLen], ep, 1);
    }

    private static ConfigPayload FindLastConfig(SecureSession phone, RecordingTransport transport)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        ConfigPayload? found = null;
        foreach (var pkt in transport.Sent)
        {
            if (!phone.TryDecrypt(pkt.Data, plain, out int pLen, out _))
                continue;
            if (!FrameReader.TryReadHeader(plain[..pLen], out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _))
                continue;
            if (hdr.Type != MessageType.Config)
                continue;
            Assert.True(FrameReader.TryUnwrapReliable(in hdr, payload, out bool hasRel, out _, out ReadOnlySpan<byte> body, out _));
            Assert.True(hasRel);
            Assert.True(FrameReader.TryReadConfig(body, out ConfigPayload cfg, out _));
            found = cfg;
        }
        Assert.True(found.HasValue, "Expected an encrypted reliable CONFIG frame.");
        return found!.Value;
    }

    private static bool HasAckForMsgId(SecureSession phone, RecordingTransport transport, ushort expectedMsgId)
    {
        Span<byte> plain = stackalloc byte[ProtocolConstants.MaxFrameSize];
        foreach (var pkt in transport.Sent)
        {
            if (!phone.TryDecrypt(pkt.Data, plain, out int pLen, out _))
                continue;
            if (!FrameReader.TryReadHeader(plain[..pLen], out FrameHeader hdr, out ReadOnlySpan<byte> payload, out _))
                continue;
            if (hdr.Type == MessageType.Ack && FrameReader.TryReadAck(payload, out AckPayload ack, out _) && ack.AckMsgId == expectedMsgId)
                return true;
        }
        return false;
    }

    private sealed class RecordingPcInputSink : IPcInputSink
    {
        public List<KeyboardPayload> KeyboardEvents { get; } = [];
        public List<MousePayload> MouseEvents { get; } = [];
        public int ReleaseAllCalls { get; private set; }

        public void ApplyKeyboard(in KeyboardPayload payload) => KeyboardEvents.Add(payload);
        public void ApplyMouse(in MousePayload payload) => MouseEvents.Add(payload);
        public void ReleaseAll() => ReleaseAllCalls++;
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
            foreach (TrustedDeviceRecord r in _devices.Values)
            {
                if (r.PublicKey.AsSpan().SequenceEqual(publicKey)) { record = r; return true; }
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
        public bool DeleteHostIdentity() { _identity = null; return true; }
    }
}
