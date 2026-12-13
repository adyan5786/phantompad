using System.Net;
using PhantomPad.Core.Pad;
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

        runtime.StopListening();
        Assert.Equal(HostRuntimeState.Idle, runtime.State);
        Assert.Equal([HostRuntimeState.Listening, HostRuntimeState.Idle], states);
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
        public EndPoint LocalEndPoint { get; } = localEndPoint;
        public int Send(ReadOnlySpan<byte> frame, EndPoint remoteEndPoint) => frame.Length;

        public async Task RunAsync(DatagramReceiveHandler onReceive, CancellationToken ct)
        {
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
        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record) { record = null; return false; }
        public void SaveDevice(TrustedDeviceRecord record) => _devices.Add(record);
        public bool RevokeDevice(string deviceId) => false;
        public bool ForgetDevice(string deviceId) => false;
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) { }
        public HostIdentityKeyPair GetOrCreateHostIdentity() => _identity;
        public bool DeleteHostIdentity() => false;
    }
}
