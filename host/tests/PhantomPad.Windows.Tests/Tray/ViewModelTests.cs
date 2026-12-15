using PhantomPad.App.ViewModels;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Session;
using PhantomPad.Core.Stats;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Core.Trust;
using PhantomPad.Windows.Network;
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
    public void ConnectViewModel_TracksWaitingConnectedNetworksAndLastConnected()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        DateTimeOffset now = new(2026, 1, 1, 12, 0, 0, TimeSpan.Zero);
        var clock = new StepClock(now);
        bool allowPublic = false;

        var check = new NetworkCheckResult(
            [
                new NetworkAdapterInfo(1, "{1}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
                new NetworkAdapterInfo(2, "{2}", "Ethernet", "Realtek PCIe", "10.0.0.5", NetworkAdapterType.Ethernet, NetworkCategory.Public, true),
                new NetworkAdapterInfo(3, "{3}", "Down", "Down NIC", "172.16.0.1", NetworkAdapterType.Ethernet, NetworkCategory.Private, false),
            ],
            WifiPowerSaveState.MaximumPerformance,
            WifiBand.Band5GHz,
            []);

        using var vm = new ConnectViewModel(
            status,
            pair,
            store,
            clock,
            () => check,
            () => 26760,
            () => allowPublic);

        Assert.Equal("Paused", vm.StatusLineText);
        Assert.False(vm.IsConnected);
        Assert.Equal("None yet", vm.LastConnectedText);
        Assert.Equal(2, vm.NetworkRows.Count);
        Assert.Equal("Ready", vm.NetworkRows[0].StatusTag);
        Assert.True(vm.NetworkRows[0].IsReady);
        Assert.Equal("192.168.1.10:26760", vm.NetworkRows[0].AddressAndPort);
        Assert.Equal("Needs a fix", vm.NetworkRows[1].StatusTag);
        Assert.False(vm.NetworkRows[1].IsReady);

        allowPublic = true;
        vm.Refresh();
        Assert.Equal("Ready", vm.NetworkRows[1].StatusTag);

        status.UpdateRuntime(HostRuntimeState.Listening, "0.0.0.0:26760", null, null);
        Assert.Equal("Waiting for a phone", vm.StatusLineText);

        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 8", CreateKey(1), now.AddDays(-1), now.AddMinutes(-5)));
        status.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null, "192.168.1.42:54321");
        status.UpdateStats(new HostStatsSample(now, 125, 0, 8.4, 100, 0, 0, 0, 3));

        Assert.True(vm.IsConnected);
        Assert.Equal("Connected: Pixel 8, Wi-Fi, 8.4 ms", vm.StatusLineText);
        Assert.Equal("Pixel 8 (5 min ago)", vm.LastConnectedText);
    }

    [Fact]
    public void ConnectViewModel_TracksPairingWaitingPendingDeclinedAcceptedSucceededAndTimeout()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);

        using var vm = new ConnectViewModel(status, pair, store, new StepClock(DateTimeOffset.UtcNow), () => check);

        Assert.Equal(PairFlowState.Idle, vm.PairFlowState);
        Assert.True(vm.CanStartPairing);
        Assert.False(vm.IsPairingOpen);

        pair.OnWindowOpened("0.0.0.0:26760");
        Assert.Equal(PairFlowState.Waiting, vm.PairFlowState);
        Assert.True(vm.IsPairingOpen);
        Assert.False(vm.CanStartPairing);
        Assert.Equal("120 s remaining", vm.PairingRemainingText);

        vm.UpdatePairingRemaining(TimeSpan.FromSeconds(42.2));
        Assert.Equal("43 s remaining", vm.PairingRemainingText);

        pair.OnRequestReceived("Pixel 8", "482910");
        Assert.Equal(PairFlowState.PendingRequest, vm.PairFlowState);
        Assert.True(vm.HasPendingPairRequest);
        Assert.Equal("Pixel 8", vm.PairingDeviceName);
        Assert.Equal("482910", vm.PairingCode);

        pair.OnDeclinedLocally();
        Assert.Equal(PairFlowState.Declined, vm.PairFlowState);
        Assert.False(vm.HasPendingPairRequest);
        Assert.True(vm.IsPairingOpen);

        pair.OnRequestReceived("Pixel 8", "123456");
        pair.OnAcceptedLocally();
        Assert.Equal(PairFlowState.Accepted, vm.PairFlowState);
        Assert.False(vm.HasPendingPairRequest);

        pair.OnPairingSucceeded("Pixel 8");
        Assert.Equal(PairFlowState.Succeeded, vm.PairFlowState);
        Assert.False(vm.IsPairingOpen);
        Assert.True(vm.ShowPairingFeedback);

        pair.OnWindowOpened(null);
        pair.OnWindowClosed("Expired");
        Assert.Equal(PairFlowState.TimedOut, vm.PairFlowState);
        Assert.False(vm.IsPairingOpen);
        Assert.True(vm.CanStartPairing);
        Assert.True(vm.ShowPairingFeedback);
        Assert.Equal(0, pair.RemainingSeconds);
    }

    [Fact]
    public void ConnectViewModel_CancelPairingResetsToIdleAndAllowsRestartingImmediately()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);

        using var vm = new ConnectViewModel(status, pair, store, new StepClock(DateTimeOffset.UtcNow), () => check);

        // Cancel while waiting for a phone
        pair.OnWindowOpened("0.0.0.0:26760");
        Assert.True(vm.IsPairingOpen);
        Assert.False(vm.CanStartPairing);

        vm.CancelPairing();
        Assert.Equal(PairFlowState.Idle, vm.PairFlowState);
        Assert.False(vm.IsPairingOpen);
        Assert.True(vm.CanStartPairing);
        Assert.False(vm.ShowPairingFeedback);
        Assert.Equal(0, pair.RemainingSeconds);
        Assert.Equal(string.Empty, vm.PairingRemainingText);

        // Start a new pairing session right after cancelling, receive a 6-digit code, and cancel again
        pair.OnWindowOpened("0.0.0.0:26760");
        pair.OnRequestReceived("Pixel 8", "654321");
        Assert.True(vm.IsPairingOpen);
        Assert.False(vm.CanStartPairing);
        Assert.True(vm.HasPendingPairRequest);
        Assert.Equal("654321", vm.PairingCode);

        vm.CancelPairing();
        Assert.Equal(PairFlowState.Idle, vm.PairFlowState);
        Assert.False(vm.IsPairingOpen);
        Assert.True(vm.CanStartPairing);
        Assert.False(vm.HasPendingPairRequest);
        Assert.Equal("------", vm.PairingCode);
        Assert.False(vm.ShowPairingFeedback);

        // Can start pairing again after Declined/Accepted close
        pair.OnWindowOpened("0.0.0.0:26760");
        pair.OnRequestReceived("Pixel 8", "111222");
        pair.OnDeclinedLocally();
        vm.CancelPairing();
        Assert.True(vm.CanStartPairing);

        pair.OnWindowOpened("0.0.0.0:26760");
        pair.OnRequestReceived("Pixel 8", "333444");
        pair.OnAcceptedLocally();
        vm.CancelPairing();
        Assert.True(vm.CanStartPairing);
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
