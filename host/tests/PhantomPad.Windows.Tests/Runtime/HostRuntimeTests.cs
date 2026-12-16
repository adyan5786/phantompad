using System.Net;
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
        public event Action<byte, byte>? Rumble { add { } remove { } }
        public PadResult Plug() { IsPlugged = true; return PadResult.Ok(); }
        public PadResult Submit(in PadState state) => PadResult.Ok();
        public void Unplug() => IsPlugged = false;
        public void Dispose() => IsPlugged = false;
    }

    private sealed class FakeTransport(EndPoint localEndPoint) : ITransport, IDisposable
    {
        private DatagramReceiveHandler? _onReceive;

        public EndPoint LocalEndPoint { get; } = localEndPoint;
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint) => frame.Length;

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
