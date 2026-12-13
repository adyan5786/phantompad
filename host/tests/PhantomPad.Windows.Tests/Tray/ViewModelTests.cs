using PhantomPad.App.ViewModels;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Runtime;
using Xunit;

namespace PhantomPad.Windows.Tests.Tray;

public sealed class ViewModelTests
{
    [Fact]
    public void StatusViewModel_UpdatesRuntimeStatsAndPadState()
    {
        var vm = new StatusViewModel();
        int changes = 0;
        vm.Changed += () => changes++;

        Assert.Equal("Paused (Idle)", vm.StateText);
        Assert.Equal("None", vm.ConnectedDeviceText);
        Assert.Equal("UDP (not bound)", vm.TransportText);
        Assert.Equal("Gap/RTT: - | Loss: -", vm.RttAndLossText);
        Assert.Equal("None", vm.PadButtonsText);

        vm.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null, "10.70.86.15:54321");
        Assert.Equal("Connected", vm.StateText);
        Assert.Equal("Pixel 8", vm.ConnectedDeviceText);
        Assert.Equal("UDP 10.70.86.15:54321", vm.TransportText);

        vm.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null);
        Assert.Equal("UDP (Connected)", vm.TransportText);

        var sample = new HostStatsSample(
            DateTimeOffset.UtcNow,
            FramesPerSec: 125,
            StaleDrops: 0,
            LongestGapMs: 8.4,
            RxReceived: 1000,
            RxLost: 2,
            RxOutOfOrder: 1,
            LossPct: 0.2,
            HostLoadPct: 5);
        vm.UpdateStats(sample);
        Assert.Contains("8.4 ms", vm.RttAndLossText);
        Assert.Contains("0.2%", vm.RttAndLossText);
        Assert.Contains("125 fps", vm.RttAndLossText);

        vm.UpdatePadState(new PadState(PadButtons.A | PadButtons.RB, 1000, -2000, 300, -400, 128, 255));
        Assert.Contains("A", vm.PadButtonsText);
        Assert.Contains("RB", vm.PadButtonsText);
        Assert.Contains("LS (1000, -2000)", vm.PadAxesText);
        Assert.Contains("LT 128 RT 255", vm.PadAxesText);

        vm.UpdateRuntime(HostRuntimeState.Listening, "0.0.0.0:26760", null, null);
        Assert.Equal("Listening", vm.StateText);
        Assert.Equal("None", vm.ConnectedDeviceText);
        Assert.Equal("UDP 0.0.0.0:26760", vm.TransportText);
        Assert.Equal("Gap/RTT: - | Loss: -", vm.RttAndLossText);
        Assert.Equal(PadState.Neutral, vm.CurrentPadState);
        Assert.Equal(5, changes);

        vm.UpdateRuntime(HostRuntimeState.Idle, "0.0.0.0:26760", null, null);
        Assert.Equal("UDP (not bound)", vm.TransportText);
    }

    [Fact]
    public void PairViewModel_TracksWindowAndRequestLifecycle()
    {
        var vm = new PairViewModel();

        Assert.False(vm.IsWindowOpen);
        Assert.True(vm.CanOpenWindow);
        Assert.False(vm.CanAcceptOrDecline);

        vm.OnWindowOpened("0.0.0.0:26760");
        Assert.True(vm.IsWindowOpen);
        Assert.False(vm.CanOpenWindow);
        Assert.True(vm.CanCloseWindow);
        Assert.False(vm.CanAcceptOrDecline);

        vm.OnRequestReceived("Pixel 8", "482910");
        Assert.True(vm.HasPendingRequest);
        Assert.True(vm.CanAcceptOrDecline);
        Assert.Equal("Pixel 8", vm.RequestingDeviceName);
        Assert.Equal("482910", vm.PairingCode);

        vm.OnDeclinedLocally();
        Assert.False(vm.HasPendingRequest);
        Assert.False(vm.CanAcceptOrDecline);
        Assert.True(vm.IsWindowOpen);

        vm.OnRequestReceived("Pixel 8", "123456");
        vm.OnAcceptedLocally();
        Assert.False(vm.HasPendingRequest);

        vm.OnPairingSucceeded("Pixel 8");
        Assert.False(vm.IsWindowOpen);
        Assert.True(vm.CanOpenWindow);
        Assert.Contains("Pixel 8", vm.StatusMessage);

        vm.OnWindowOpened(null);
        vm.OnWindowClosed("Timeout");
        Assert.False(vm.IsWindowOpen);
        Assert.Contains("Timeout", vm.StatusMessage);
    }

    [Fact]
    public void DevicesViewModel_ListsRevokesAndRenamesDevices()
    {
        var store = new InMemoryTrustedStore();
        DateTimeOffset t0 = new(2026, 1, 1, 0, 0, 0, TimeSpan.Zero);
        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Old Phone", CreateKey(1), t0, t0));
        store.SaveDevice(new TrustedDeviceRecord("dev-2", "New Phone", CreateKey(2), t0, t0.AddMinutes(5)));

        var vm = new DevicesViewModel(store);

        Assert.Equal(2, vm.Devices.Count);
        Assert.Equal("dev-2", vm.Devices[0].DeviceId);

        Assert.False(vm.Rename("dev-1", "   "));
        Assert.False(vm.Rename("missing", "Valid"));
        Assert.True(vm.Rename("dev-1", "  Living Room Pad  "));
        Assert.Equal("Living Room Pad", vm.Devices.Single(d => d.DeviceId == "dev-1").Name);

        Assert.False(vm.Revoke("missing"));
        Assert.True(vm.Revoke("dev-2"));
        Assert.True(vm.Devices.Single(d => d.DeviceId == "dev-2").Revoked);
    }

    [Fact]
    public void DebugCountersViewModel_ComputesDeltaCpuAndAllocationsPerSecond()
    {
        var clock = new StepClock(new DateTimeOffset(2026, 1, 1, 0, 0, 0, TimeSpan.Zero));
        long workingSet = 42L * 1024 * 1024;
        TimeSpan cpu = TimeSpan.FromSeconds(1);
        long allocBytes = 10_240;
        (int, int, int) gc = (3, 1, 0);

        var vm = new DebugCountersViewModel(
            clock,
            () => workingSet,
            () => cpu,
            () => allocBytes,
            () => gc,
            processorCount: 2);

        DebugCountersSnapshot s1 = vm.Sample();
        Assert.Equal(42.0, s1.WorkingSetMb, 1);
        Assert.Equal(0.0, s1.CpuPct, 2);
        Assert.Equal(0.0, s1.AllocationsPerSecKb, 1);
        Assert.Equal("G0: 3 | G1: 1 | G2: 0", vm.GcCollectionsText);

        clock.Advance(TimeSpan.FromSeconds(2));
        workingSet = 44L * 1024 * 1024;
        cpu += TimeSpan.FromMilliseconds(400);
        allocBytes += 20_480;
        gc = (4, 1, 0);

        DebugCountersSnapshot s2 = vm.Sample();
        Assert.Equal(44.0, s2.WorkingSetMb, 1);
        Assert.Equal(10.0, s2.CpuPct, 2);
        Assert.Equal(10.0, s2.AllocationsPerSecKb, 1);
        Assert.Equal("44.0 MB", vm.WorkingSetText);
        Assert.Equal("10.00 %", vm.CpuText);
        Assert.Equal("10.0 KB/s", vm.AllocationsPerSecText);
    }

    private sealed class StepClock(DateTimeOffset initial) : IClock
    {
        public DateTimeOffset UtcNow { get; private set; } = initial;
        public void Advance(TimeSpan delta) => UtcNow += delta;
        public IDisposable Schedule(TimeSpan delay, Action callback) => throw new NotSupportedException();
    }

    private static byte[] CreateKey(byte seed)
    {
        var key = new byte[SecureSession.StaticKeySize];
        Array.Fill(key, seed);
        return key;
    }

    private sealed class InMemoryTrustedStore : ITrustedStore
    {
        private readonly Dictionary<string, TrustedDeviceRecord> _devices = new(StringComparer.Ordinal);
        private HostIdentityKeyPair? _identity;

        public event EventHandler<StoreCorruptedEventArgs>? StoreCorrupted { add { } remove { } }
        public IReadOnlyList<TrustedDeviceRecord> GetDevices() => [.. _devices.Values];

        public bool TryGetDevice(string deviceId, out TrustedDeviceRecord? record) =>
            _devices.TryGetValue(deviceId, out record);

        public bool TryFindDeviceByPublicKey(ReadOnlySpan<byte> publicKey, out TrustedDeviceRecord? record)
        {
            foreach (TrustedDeviceRecord candidate in _devices.Values)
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

        public void SaveDevice(TrustedDeviceRecord record) => _devices[record.DeviceId] = record;

        public bool RevokeDevice(string deviceId)
        {
            if (!_devices.TryGetValue(deviceId, out TrustedDeviceRecord? existing))
                return false;
            _devices[deviceId] = existing.WithRevoked(true);
            return true;
        }

        public bool ForgetDevice(string deviceId) => _devices.Remove(deviceId);
        public HostIdentityKeyPair? GetHostIdentity() => _identity;
        public void SaveHostIdentity(HostIdentityKeyPair identity) => _identity = identity;

        public HostIdentityKeyPair GetOrCreateHostIdentity()
        {
            if (_identity is not null)
                return _identity;
            using Torann.KeyPair kp = SecureSession.GenerateStaticKeyPair();
            _identity = new HostIdentityKeyPair(kp.PublicKey.ToArray(), kp.PrivateKey.ToArray());
            return _identity;
        }

        public bool DeleteHostIdentity()
        {
            bool had = _identity is not null;
            _identity = null;
            return had;
        }
    }
}
