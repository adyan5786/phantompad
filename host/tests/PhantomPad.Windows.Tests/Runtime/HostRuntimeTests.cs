using System.Net;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Runtime;
using Xunit;

namespace PhantomPad.Windows.Tests.Runtime;

public sealed class HostRuntimeTests
{
    [Fact]
    public void StartAndStopListening_TransitionsIdleListeningIdle()
    {
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        var states = new List<HostRuntimeState>();
        runtime.StateChanged += states.Add;

        Assert.Equal(HostRuntimeState.Idle, runtime.State);
        Assert.True(runtime.TryStartListening(new HostRuntimeOptions { EnableStatsCsv = false }));
        Assert.Equal(HostRuntimeState.Listening, runtime.State);
        Assert.NotNull(runtime.LocalEndPoint);
        Assert.Null(runtime.DsuLocalEndPoint);

        runtime.StopListening();
        Assert.Equal(HostRuntimeState.Idle, runtime.State);
        Assert.Equal([HostRuntimeState.Listening, HostRuntimeState.Idle], states);
    }

    [Fact]
    public void StartListening_WithDsuEnabled_BindsLoopbackOnlyAndStopsCleanly()
    {
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep),
            static ep => new FakeTransport(ep));

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            DsuEnabled = true,
            DsuPort = 26765,
        }));
        var dsuEp = Assert.IsType<IPEndPoint>(runtime.DsuLocalEndPoint);
        Assert.Equal(IPAddress.Loopback, dsuEp.Address);
        Assert.Equal(26765, dsuEp.Port);

        runtime.StopListening();
        Assert.Null(runtime.DsuLocalEndPoint);
    }

    [Fact]
    public void StartListening_WhenPadFactoryThrows_SetsErrorState()
    {
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => throw new InvalidOperationException("ViGEmBus missing"),
            static (ep, _, _) => new FakeTransport(ep));

        string? error = null;
        runtime.ErrorOccurred += msg => error = msg;

        Assert.False(runtime.TryStartListening(new HostRuntimeOptions { EnableStatsCsv = false }));
        Assert.Equal(HostRuntimeState.Error, runtime.State);
        Assert.Equal("ViGEmBus missing", error);
        Assert.Equal("ViGEmBus missing", runtime.LastError);
    }

    [Fact]
    public void StartPairing_OpensSessionAndDisposesCleanly()
    {
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            SystemClock.Instance,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        using PairingSessionHandle pairing = runtime.StartPairing(new HostRuntimeOptions { EnableStatsCsv = false });
        pairing.Window.Open();
        Assert.True(pairing.Window.IsOpen);
        Assert.NotNull(pairing.LocalEndPoint);
    }

    [Fact]
    public void IdleListening_NoSession_SchedulesZeroTimers()
    {
        var clock = new CountingClock();
        using var runtime = new HostRuntime(
            new InMemoryTrustedStore(),
            clock,
            static () => new FakePad(),
            static (ep, _, _) => new FakeTransport(ep));

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions { EnableStatsCsv = false }));
        Assert.Equal(HostRuntimeState.Listening, runtime.State);
        Assert.Equal(0, clock.ScheduleCalls);
        Assert.Equal(0, clock.ActiveTimers);

        runtime.StopListening();
        Assert.Equal(0, clock.ActiveTimers);
    }

    [Fact]
    public void ConnectedEndPoint_IsNullWhileListening_AndMatchesPeerWhenConnected()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        FakeTransport? transport = null;
        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            static () => new FakePad(),
            (ep, _, _) => transport = new FakeTransport(ep));

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions { EnableStatsCsv = false }));
        Assert.Null(runtime.ConnectedEndPoint);

        using SecureSession phoneSession = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current);
        byte[] msg0 = new byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phoneSession.TryWriteHandshakeFrame(
            new ReliablePrefix(1, 0),
            frameCounter: 1,
            msg0,
            out int msg0Len,
            out _));

        var peerEndPoint = new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234);
        transport!.Deliver(msg0.AsSpan(0, msg0Len), peerEndPoint);

        Assert.Equal(HostRuntimeState.Connected, runtime.State);
        Assert.Equal(peerEndPoint, runtime.ConnectedEndPoint);

        runtime.StopListening();
        Assert.Null(runtime.ConnectedEndPoint);
    }

    [Fact]
    public void Backend_ControllerSwitch_NeutralizesUnplugsAndReplugsCleanly()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        var backend = new FakePadBackend();
        FakeTransport? transport = null;
        var clock = new CountingClock();

        using var runtime = new HostRuntime(
            store,
            clock,
            transportFactory: (ep, _, _) => transport = new FakeTransport(ep),
            padBackend: backend);

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            ControllerType = VirtualControllerType.Xbox360,
        }));
        Assert.Equal([VirtualControllerType.Xbox360], backend.CreatedTypes);
        Assert.Equal(0, clock.ScheduleCalls);

        using SecureSession phoneSession = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current);

        var peerEndPoint = new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234);
        SendHandshakeAndState(phoneSession, transport!, peerEndPoint, PadButtons.A, motionFlags: 0);

        FakePad xboxPad = backend.CreatedPads[0];
        Assert.True(xboxPad.IsPlugged);
        Assert.Equal(HostRuntimeState.Connected, runtime.State);

        int disconnects = 0;
        runtime.DeviceDisconnected += () => disconnects++;

        Assert.True(runtime.TrySetControllerType(VirtualControllerType.DualShock4));
        Assert.Equal(VirtualControllerType.DualShock4, runtime.ControllerType);
        Assert.Equal([VirtualControllerType.Xbox360, VirtualControllerType.DualShock4], backend.CreatedTypes);
        Assert.Equal(0, disconnects);
        Assert.Equal(HostRuntimeState.Connected, runtime.State);

        // Old pad must have been neutralized, unplugged, and disposed.
        Assert.False(xboxPad.IsPlugged);
        Assert.True(xboxPad.Disposed);
        Assert.Equal(PadState.Neutral, xboxPad.Submissions[^1]);

        // New pad must be plugged and ready.
        FakePad ds4Pad = backend.CreatedPads[1];
        Assert.True(ds4Pad.IsPlugged);
    }

    [Fact]
    public void MotionForwarding_AndLiveTelemetrySnapshot_IncludesPadStateMotionAndLightbar()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        var backend = new FakePadBackend();
        FakeTransport? transport = null;

        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            transportFactory: (ep, _, _) => transport = new FakeTransport(ep),
            dsuTransportFactory: static ep => new FakeTransport(ep),
            padBackend: backend);

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            DsuEnabled = true,
            DsuPort = 26766,
            ControllerType = VirtualControllerType.DualShock4,
        }));

        using SecureSession phoneSession = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current);

        var peerEndPoint = new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234);
        SendHandshakeAndState(
            phoneSession,
            transport!,
            peerEndPoint,
            PadButtons.X,
            gyroX: 120,
            gyroY: -240,
            gyroZ: 360,
            accelX: 0,
            accelY: 0,
            accelZ: 4096,
            motionFlags: ProtocolConstants.MotionFlagValid);

        FakePad ds4Pad = backend.CreatedPads[0];
        Assert.Single(ds4Pad.MotionSubmissions);
        MotionSample receivedMotion = ds4Pad.MotionSubmissions[0];
        Assert.True(receivedMotion.IsValid);
        Assert.Equal((short)120, receivedMotion.GyroX);
        Assert.Equal((short)-240, receivedMotion.GyroY);
        Assert.Equal((short)360, receivedMotion.GyroZ);
        Assert.Equal((short)4096, receivedMotion.AccelZ);
        Assert.False(runtime.IsDsuActive);
        Assert.Null(runtime.DsuLocalEndPoint);
        Assert.Null(runtime.IsDsuMotionValid);

        var feedback = new PadFeedback(LargeMotor: 180, SmallMotor: 90, LightbarR: 10, LightbarG: 140, LightbarB: 255, HasLightbar: true);
        ds4Pad.RaiseFeedback(feedback);

        LiveTelemetrySnapshot snapshot = runtime.GetLiveTelemetry();
        Assert.Equal(PadButtons.X, snapshot.State.Buttons);
        Assert.Equal(receivedMotion, snapshot.Motion);
        Assert.Equal(feedback, snapshot.Feedback);
    }

    [Fact]
    public void DsuAutoPause_PausesInDualShock4Mode_AndResumesInXbox360Mode()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        var backend = new FakePadBackend();
        FakeTransport? transport = null;

        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            transportFactory: (ep, _, _) => transport = new FakeTransport(ep),
            dsuTransportFactory: static ep => new FakeTransport(ep),
            padBackend: backend);

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            DsuEnabled = true,
            DsuPort = 26767,
            ControllerType = VirtualControllerType.Xbox360,
        }));
        Assert.True(runtime.IsDsuActive);
        Assert.NotNull(runtime.DsuLocalEndPoint);

        var streamingEvents = new List<bool>();
        var motionValidEvents = new List<bool?>();
        runtime.DsuStreamingChanged += streamingEvents.Add;
        runtime.DsuMotionValidChanged += motionValidEvents.Add;

        Assert.True(runtime.TrySetControllerType(VirtualControllerType.DualShock4));
        Assert.False(runtime.IsDsuActive);
        Assert.Null(runtime.DsuLocalEndPoint);
        Assert.Contains(false, streamingEvents);
        Assert.Contains(null, motionValidEvents);

        Assert.True(runtime.TrySetControllerType(VirtualControllerType.Xbox360));
        Assert.True(runtime.IsDsuActive);
        var dsuEp = Assert.IsType<IPEndPoint>(runtime.DsuLocalEndPoint);
        Assert.Equal(IPAddress.Loopback, dsuEp.Address);
        Assert.Equal(26767, dsuEp.Port);

        // Starting directly in DualShock4 mode keeps DSU paused until switching back to Xbox360.
        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            DsuEnabled = true,
            DsuPort = 26768,
            ControllerType = VirtualControllerType.DualShock4,
        }));
        Assert.False(runtime.IsDsuActive);
        Assert.Null(runtime.DsuLocalEndPoint);

        Assert.True(runtime.TrySetControllerType(VirtualControllerType.Xbox360));
        Assert.True(runtime.IsDsuActive);
        Assert.Equal(26768, Assert.IsType<IPEndPoint>(runtime.DsuLocalEndPoint).Port);

        runtime.StopListening();
        Assert.False(runtime.IsDsuActive);
    }

    [Fact]
    public void SameDeviceRehandshakeWhileConnected_SuppressesDuplicateDeviceConnected()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        FakeTransport? transport = null;
        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            static () => new FakePad(),
            (ep, _, _) => transport = new FakeTransport(ep));

        var connectedNames = new List<string>();
        runtime.DeviceConnected += connectedNames.Add;

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions { EnableStatsCsv = false }));

        var peerEndPoint = new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234);
        using (SecureSession phone1 = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current))
        {
            SendHandshakeAndState(phone1, transport!, peerEndPoint, PadButtons.A);
        }

        Assert.Equal(HostRuntimeState.Connected, runtime.State);
        Assert.Equal(["Pixel 8"], connectedNames);

        // Re-handshake from the same device while still Connected must suppress duplicate event.
        using (SecureSession phone2 = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current))
        {
            SendHandshakeAndState(phone2, transport!, peerEndPoint, PadButtons.B);
        }

        Assert.Equal(HostRuntimeState.Connected, runtime.State);
        Assert.Equal(["Pixel 8"], connectedNames);

        // After stopping and re-listening (transitioning out of Connected), reconnecting fires again.
        runtime.StopListening();
        Assert.True(runtime.TryStartListening(new HostRuntimeOptions { EnableStatsCsv = false }));
        using (SecureSession phone3 = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current))
        {
            SendHandshakeAndState(phone3, transport!, peerEndPoint, PadButtons.X);
        }

        Assert.Equal(["Pixel 8", "Pixel 8"], connectedNames);
    }

    [Fact]
    public void TrySetControllerType_WhenPlugFailsAfterSwap_RollsBackTypePadAndDsu()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKeyPair = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKeyPair.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        var backend = new FailSecondPlugBackend();
        FakeTransport? transport = null;
        string? lastError = null;

        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            transportFactory: (ep, _, _) => transport = new FakeTransport(ep),
            dsuTransportFactory: static ep => new FakeTransport(ep),
            padBackend: backend);
        runtime.ErrorOccurred += msg => lastError = msg;

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            DsuEnabled = true,
            DsuPort = 26771,
            ControllerType = VirtualControllerType.Xbox360,
        }));
        Assert.True(runtime.IsDsuActive);

        using SecureSession phoneSession = SecureSession.CreateReconnectInitiator(
            phoneKeyPair,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current);
        SendHandshakeAndState(phoneSession, transport!, new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234), PadButtons.A);

        Assert.False(runtime.TrySetControllerType(VirtualControllerType.DualShock4));
        Assert.NotNull(lastError);
        Assert.Equal(VirtualControllerType.Xbox360, runtime.ControllerType);
        Assert.True(runtime.IsDsuActive);
        Assert.True(backend.CreatedPads[0].IsPlugged);
        Assert.False(backend.CreatedPads[0].Disposed);
        Assert.True(backend.CreatedPads[1].Disposed);
    }

    [Fact]
    public async Task StopAll_DuringDsuResume_DisposesUnpublishedDsuTransport()
    {
        var store = new InMemoryTrustedStore();
        var backend = new FakePadBackend();
        var dsuCreateEntered = new ManualResetEventSlim(false);
        var allowDsuCreateExit = new ManualResetEventSlim(false);
        var dsuTransports = new List<TrackingFakeTransport>();
        int dsuCreateCount = 0;

        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            transportFactory: static (ep, _, _) => new FakeTransport(ep),
            dsuTransportFactory: ep =>
            {
                int call = Interlocked.Increment(ref dsuCreateCount);
                if (call == 2)
                {
                    dsuCreateEntered.Set();
                    allowDsuCreateExit.Wait(TimeSpan.FromSeconds(5));
                }

                var t = new TrackingFakeTransport(ep);
                lock (dsuTransports)
                    dsuTransports.Add(t);
                return t;
            },
            padBackend: backend);

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            DsuEnabled = true,
            DsuPort = 26772,
            ControllerType = VirtualControllerType.Xbox360,
        }));
        Assert.True(runtime.TrySetControllerType(VirtualControllerType.DualShock4));
        Assert.False(runtime.IsDsuActive);

        Task switchBack = Task.Run(() => runtime.TrySetControllerType(VirtualControllerType.Xbox360));
        Assert.True(dsuCreateEntered.Wait(TimeSpan.FromSeconds(5)));

        // StopListening waits on _lifecycleLock while switchBack finishes, then tears down cleanly.
        Task stopTask = Task.Run(() => runtime.StopListening());
        await Task.Delay(30);
        allowDsuCreateExit.Set();

        await Task.WhenAll(switchBack, stopTask);
        Assert.False(runtime.IsDsuActive);
        Assert.Null(runtime.DsuLocalEndPoint);
        Assert.Equal(2, dsuTransports.Count);
        Assert.All(dsuTransports, t => Assert.True(t.Disposed));
    }

    [Fact]
    public void DeviceConnected_DedupesByDeviceId_AndResetsOnByeDuringGrace()
    {
        var store = new InMemoryTrustedStore();
        HostIdentityKeyPair hostIdentity = store.GetOrCreateHostIdentity();
        using Torann.KeyPair phoneKey1 = SecureSession.GenerateStaticKeyPair();
        using Torann.KeyPair phoneKey2 = SecureSession.GenerateStaticKeyPair();
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-1",
            "Pixel 8",
            phoneKey1.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));
        store.SaveDevice(new TrustedDeviceRecord(
            "dev-2",
            "Pixel 8",
            phoneKey2.PublicKey.ToArray(),
            DateTimeOffset.UtcNow,
            DateTimeOffset.UtcNow));

        FakeTransport? transport = null;
        using var runtime = new HostRuntime(
            store,
            SystemClock.Instance,
            static () => new FakePad(),
            (ep, _, _) => transport = new FakeTransport(ep));

        var connectedNames = new List<string>();
        runtime.DeviceConnected += connectedNames.Add;

        Assert.True(runtime.TryStartListening(new HostRuntimeOptions
        {
            EnableStatsCsv = false,
            SuspendGrace = TimeSpan.FromSeconds(10),
        }));

        var peer1 = new IPEndPoint(IPAddress.Parse("10.70.86.12"), 51234);
        using (SecureSession phone1 = SecureSession.CreateReconnectInitiator(
            phoneKey1,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current))
        {
            SendHandshakeAndState(phone1, transport!, peer1, PadButtons.A);

            // Send BYE while in Connected (starts grace; pad still plugged).
            byte[] plainBye = new byte[ProtocolConstants.MaxFrameSize];
            byte[] encBye = new byte[plainBye.Length + ProtocolConstants.AeadTagSize];
            var byeHeader = new FrameHeader(ProtocolConstants.Version1, MessageType.Bye, FrameFlags.None, phone1.SessionId, 2);
            var byePayload = new ByePayload(ByeReason.Suspend, default);
            ReliablePrefix? noPrefix = null;
            Assert.True(FrameWriter.TryWriteBye(plainBye, in byeHeader, in byePayload, in noPrefix, out int byeLen));
            Assert.True(phone1.Encrypt(plainBye.AsSpan(0, byeLen), encBye, out int encByeLen, out _));
            transport!.Deliver(encBye.AsSpan(0, encByeLen), peer1);
        }

        Assert.Equal(["Pixel 8"], connectedNames);

        // Same-named different device (dev-2) immediately after BYE must fire DeviceConnected.
        var peer2 = new IPEndPoint(IPAddress.Parse("10.70.86.13"), 51235);
        using (SecureSession phone2 = SecureSession.CreateReconnectInitiator(
            phoneKey2,
            hostIdentity.PublicKey,
            versionRange: ProtocolVersionRange.Current))
        {
            SendHandshakeAndState(phone2, transport!, peer2, PadButtons.B);
        }

        Assert.Equal(["Pixel 8", "Pixel 8"], connectedNames);
    }

    private sealed class FailSecondPlugBackend : IVirtualPadBackend
    {
        public string Name => "FailSecondPlug";
        public List<FakePad> CreatedPads { get; } = [];
        public PadResult CheckDriverAvailable() => PadResult.Ok();
        public PadResult<IVirtualPad> CreatePad(VirtualControllerType type)
        {
            var pad = new FakePad();
            if (CreatedPads.Count == 1)
                pad.FailPlug = true;
            CreatedPads.Add(pad);
            return PadResult<IVirtualPad>.Ok(pad);
        }
    }

    private sealed class TrackingFakeTransport(EndPoint localEndPoint) : ITransport, IDisposable
    {
        public bool Disposed { get; private set; }
        public EndPoint LocalEndPoint { get; } = localEndPoint;
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint) => frame.Length;
        public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken ct)
        {
            try { await Task.Delay(Timeout.Infinite, ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { }
        }
        public void Dispose() => Disposed = true;
    }

    private static void SendHandshakeAndState(
        SecureSession phoneSession,
        FakeTransport transport,
        IPEndPoint peerEndPoint,
        PadButtons buttons,
        short gyroX = 0,
        short gyroY = 0,
        short gyroZ = 0,
        short accelX = 0,
        short accelY = 0,
        short accelZ = 0,
        ushort motionFlags = 0)
    {
        byte[] msg0 = new byte[ProtocolConstants.MaxFrameSize];
        Assert.True(phoneSession.TryWriteHandshakeFrame(
            new ReliablePrefix(1, 0),
            frameCounter: 1,
            msg0,
            out int msg0Len,
            out _));

        byte[] replyBytes = [];
        transport.OnSend = bytes => replyBytes = bytes.ToArray();
        transport.Deliver(msg0.AsSpan(0, msg0Len), peerEndPoint);
        Assert.NotEmpty(replyBytes);

        Assert.True(FrameReader.TryReadHeader(replyBytes, out FrameHeader replyHeader, out ReadOnlySpan<byte> replyPayload, out _));
        Assert.True(FrameReader.TryUnwrapReliable(in replyHeader, replyPayload, out _, out _, out ReadOnlySpan<byte> replyBody, out _));
        Assert.True(FrameReader.TryReadHsMsgSpan(replyBody, out HsPattern pattern, out byte msgIndex, out ReadOnlySpan<byte> noiseBytes, out _));
        Assert.True(phoneSession.TryReadHandshakeMessage(pattern, msgIndex, noiseBytes, out _));

        byte[] plainState = new byte[ProtocolConstants.HeaderSize + ProtocolConstants.StatePayloadSize];
        byte[] encState = new byte[plainState.Length + ProtocolConstants.AeadTagSize];
        var header = new FrameHeader(ProtocolConstants.Version1, MessageType.State, FrameFlags.None, phoneSession.SessionId, 1);
        var state = new StatePayload(
            Buttons: buttons,
            Latch: PadButtons.None,
            LeftX: 0,
            LeftY: 0,
            RightX: 0,
            RightY: 0,
            LeftTrigger: 0,
            RightTrigger: 0,
            GyroX: gyroX,
            GyroY: gyroY,
            GyroZ: gyroZ,
            AccelX: accelX,
            AccelY: accelY,
            AccelZ: accelZ,
            MotionFlags: motionFlags,
            PhoneTimestampUs: 1000);
        Assert.True(FrameWriter.TryWriteState(plainState, in header, in state, out int plainLen));
        Assert.True(phoneSession.Encrypt(plainState.AsSpan(0, plainLen), encState, out int encLen, out _));
        transport.Deliver(encState.AsSpan(0, encLen), peerEndPoint);
    }

    private sealed class CountingClock : IClock
    {
        public int ScheduleCalls { get; private set; }
        public int ActiveTimers;
        public DateTimeOffset UtcNow { get; } = new(2026, 1, 1, 0, 0, 0, TimeSpan.Zero);

        public IDisposable Schedule(TimeSpan delay, Action callback)
        {
            ScheduleCalls++;
            Interlocked.Increment(ref ActiveTimers);
            return new TimerHandle(this);
        }

        private sealed class TimerHandle(CountingClock owner) : IDisposable
        {
            private int _disposed;
            public void Dispose()
            {
                if (Interlocked.Exchange(ref _disposed, 1) == 0)
                    Interlocked.Decrement(ref owner.ActiveTimers);
            }
        }
    }

    private sealed class FakePad : IVirtualPad
    {
        public bool IsPlugged { get; private set; }
        public bool Disposed { get; private set; }
        public bool FailPlug { get; set; }
        public List<PadState> Submissions { get; } = [];
        public List<MotionSample> MotionSubmissions { get; } = [];
        public event Action<byte, byte>? Rumble { add { } remove { } }
        public event Action<PadFeedback>? Feedback;
        public PadResult Plug()
        {
            if (FailPlug)
                return PadResult.Fail(PadError.PlugFailed);
            IsPlugged = true;
            return PadResult.Ok();
        }
        public PadResult Submit(in PadState state) { Submissions.Add(state); return PadResult.Ok(); }
        public void SubmitMotion(in MotionSample sample) => MotionSubmissions.Add(sample);
        public void RaiseFeedback(PadFeedback feedback) => Feedback?.Invoke(feedback);
        public void Unplug() => IsPlugged = false;
        public void Dispose() { Disposed = true; IsPlugged = false; }
    }

    private sealed class FakePadBackend : IVirtualPadBackend
    {
        public string Name => "Fake";
        public List<VirtualControllerType> CreatedTypes { get; } = [];
        public List<FakePad> CreatedPads { get; } = [];
        public PadResult CheckDriverAvailable() => PadResult.Ok();
        public PadResult<IVirtualPad> CreatePad(VirtualControllerType type)
        {
            var pad = new FakePad();
            CreatedTypes.Add(type);
            CreatedPads.Add(pad);
            return PadResult<IVirtualPad>.Ok(pad);
        }
    }

    private sealed class FakeTransport(EndPoint localEndPoint) : ITransport, IDisposable
    {
        private DatagramReceiveHandler? _onReceive;

        public Action<ReadOnlySpan<byte>>? OnSend { get; set; }
        public EndPoint LocalEndPoint { get; } = localEndPoint;
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint)
        {
            OnSend?.Invoke(frame);
            return frame.Length;
        }

        public void Deliver(ReadOnlySpan<byte> datagram, EndPoint remoteEndPoint) =>
            _onReceive?.Invoke(datagram, remoteEndPoint, interfaceIndex: 0);

        public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken ct)
        {
            _onReceive = onReceive;
            try { await Task.Delay(Timeout.Infinite, ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { }
        }

        public void Dispose() { }
    }

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly HostIdentityKeyPair _identity = CreateIdentity();
        private readonly List<TrustedDeviceRecord> _devices = [];

        private static HostIdentityKeyPair CreateIdentity()
        {
            using Torann.KeyPair kp = SecureSession.GenerateStaticKeyPair();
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
