using PhantomPad.App.ViewModels;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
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
        Assert.Equal("Pairing window open on port 26760 (120 s). Waiting for phone...", vm.StatusMessage);
        Assert.DoesNotContain("0.0.0.0", vm.StatusMessage, StringComparison.Ordinal);

        vm.OnWindowOpened("0.0.0.0");
        Assert.Equal("Pairing window open (120 s). Waiting for phone...", vm.StatusMessage);

        vm.OnWindowOpened("0.0.0.0:26760");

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
        Assert.Equal("Pairing window open (120 s). Waiting for phone...", vm.StatusMessage);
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
        Assert.Equal("Not recommended", vm.NetworkRows[1].StatusTag);
        Assert.Equal(NetworkAdapterStatus.NotRecommended, vm.NetworkRows[1].Status);

        status.UpdateRuntime(HostRuntimeState.Listening, "0.0.0.0:26760", null, null);
        Assert.Equal("Waiting for a phone", vm.StatusLineText);

        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 8", CreateKey(1), now.AddDays(-1), now.AddMinutes(-5)));
        status.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null, "192.168.1.42:54321");
        status.UpdateStats(new HostStatsSample(now, 125, 0, 8.4, 100, 0, 0, 0, 3));

        Assert.True(vm.IsConnected);
        Assert.Equal("Connected: Pixel 8, Wi-Fi, 8.4 ms delay", vm.StatusLineText);
        Assert.Equal("Pixel 8 (5 min ago)", vm.LastConnectedText);
    }

    [Fact]
    public void ConnectViewModel_UsesMedianDelayOverLast5Seconds()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        DateTimeOffset t0 = new(2026, 1, 1, 12, 0, 0, TimeSpan.Zero);
        var check = new NetworkCheckResult(
            [new NetworkAdapterInfo(1, "{1}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.10", NetworkAdapterType.Wifi, NetworkCategory.Private, true)],
            WifiPowerSaveState.MaximumPerformance,
            WifiBand.Band5GHz,
            []);

        using var vm = new ConnectViewModel(status, pair, store, new StepClock(t0), () => check);
        status.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null, "192.168.1.42:54321");

        // 3 samples within 5s: [6.0, 20.0, 8.0] -> median is 8.0 (not latest 8.0/20.0)
        status.UpdateStats(new HostStatsSample(t0, 125, 0, 6.0, 100, 0, 0, 0, 3));
        status.UpdateStats(new HostStatsSample(t0.AddSeconds(1), 125, 0, 20.0, 200, 0, 0, 0, 3));
        status.UpdateStats(new HostStatsSample(t0.AddSeconds(2), 125, 0, 8.0, 300, 0, 0, 0, 3));
        Assert.Equal("Connected: Pixel 8, Wi-Fi, 8.0 ms delay", vm.StatusLineText);

        // 4th sample within 5s: [6.0, 8.0, 10.0, 20.0] -> median is (8.0 + 10.0) / 2 = 9.0
        status.UpdateStats(new HostStatsSample(t0.AddSeconds(3), 125, 0, 10.0, 400, 0, 0, 0, 3));
        Assert.Equal("Connected: Pixel 8, Wi-Fi, 9.0 ms delay", vm.StatusLineText);

        // At t0 + 7s, cutoff is t0 + 2s, so t0 (6.0) and t0 + 1s (20.0) are evicted: [8.0, 10.0, 14.0] -> median is 10.0
        status.UpdateStats(new HostStatsSample(t0.AddSeconds(7), 125, 0, 14.0, 500, 0, 0, 0, 3));
        Assert.Equal("Connected: Pixel 8, Wi-Fi, 10.0 ms delay", vm.StatusLineText);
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
        Assert.Equal("Pairing window open on port 26760 (120 s). Waiting for phone...", vm.PairingStatusMessage);
        Assert.DoesNotContain("0.0.0.0", vm.PairingStatusMessage, StringComparison.Ordinal);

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
    public void PairViewModel_DefaultCodeHasSixSlots_AndIgnoresStaleExpiredCallbackAfterCancelOrReset()
    {
        var vm = new PairViewModel();
        Assert.Equal("— — — — — —", vm.PairingCode);
        Assert.Equal(6, vm.PairingCode.Split(' ', StringSplitOptions.RemoveEmptyEntries).Length);

        vm.OnWindowOpened("0.0.0.0:26760");
        vm.OnCancelled();
        Assert.Equal(PairFlowState.Idle, vm.FlowState);
        Assert.False(vm.IsWindowOpen);
        Assert.Equal(0, vm.RemainingSeconds);

        // Late Expired/Failed/Request/Succeeded callbacks while closed must be ignored.
        vm.OnWindowClosed("Expired");
        Assert.Equal(PairFlowState.Idle, vm.FlowState);
        Assert.DoesNotContain("Expired", vm.StatusMessage, StringComparison.Ordinal);

        vm.OnRequestReceived("Pixel 8", "123456");
        Assert.False(vm.IsWindowOpen);
        Assert.False(vm.HasPendingRequest);

        vm.OnPairingFailed("stale");
        Assert.Equal(PairFlowState.Idle, vm.FlowState);

        vm.OnPairingSucceeded("Pixel 8");
        Assert.Equal(PairFlowState.Idle, vm.FlowState);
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
        Assert.Equal("— — — — — —", vm.PairingCode);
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
    public void ConnectViewModel_TracksDsuStatusStates()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);

        using var vm = new ConnectViewModel(status, pair, store, new StepClock(DateTimeOffset.UtcNow), () => check);
        int changes = 0;
        vm.Changed += () => changes++;

        Assert.False(vm.ShowDsuStatus);
        Assert.Equal("DSU: off", vm.DsuStatusText);

        status.UpdateDsu(enabled: true, streaming: false);
        Assert.False(vm.ShowDsuStatus);
        Assert.Equal("DSU: waiting for an emulator", vm.DsuStatusText);
        Assert.Equal(1, changes);

        status.UpdateDsu(enabled: true, streaming: true);
        Assert.True(vm.ShowDsuStatus);
        Assert.Equal("DSU: streaming", vm.DsuStatusText);
        Assert.Equal(2, changes);

        status.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null, "192.168.1.42:54321");
        status.UpdateDsu(enabled: true, streaming: false, motionValid: false);
        Assert.False(vm.ShowDsuStatus);
        Assert.Equal(
            "DSU: the phone is not sending motion. On your phone open Settings, Motion and choose Emulators (DSU).",
            vm.DsuStatusText);

        status.UpdateDsu(enabled: true, streaming: false, motionValid: true);
        Assert.True(vm.ShowDsuStatus);

        status.UpdateDsu(enabled: true, streaming: true, motionValid: true);
        Assert.True(vm.ShowDsuStatus);
        Assert.Equal("DSU: streaming", vm.DsuStatusText);

        status.UpdateDsu(enabled: false, streaming: true);
        Assert.False(vm.ShowDsuStatus);
        Assert.Equal("DSU: off", vm.DsuStatusText);
    }

    [Fact]
    public void ConnectViewModel_PairingOverridesPausedAndExposesPauseResumeLabel()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);

        using var vm = new ConnectViewModel(status, pair, store, new StepClock(DateTimeOffset.UtcNow), () => check);

        Assert.Equal("Paused", vm.StatusLineText);
        Assert.Equal("Paused (Idle)", status.StateText);
        Assert.Equal("Resume listening", vm.ToggleListeningButtonText);

        status.SetPairing(true);
        pair.OnWindowOpened("0.0.0.0:26760");
        Assert.Equal("Pairing...", status.StateText);
        Assert.Equal(StatusTone.Success, status.GetStatusTone());
        Assert.Equal("Pairing — waiting for phone", vm.StatusLineText);
        Assert.Equal(StatusTone.Success, vm.StatusTone);

        pair.OnRequestReceived("Pixel 8", "123456");
        Assert.Equal("Pairing...", vm.StatusLineText);

        pair.Reset();
        status.SetPairing(false);
        status.UpdateRuntime(HostRuntimeState.Listening, "0.0.0.0:26760", null, null);
        Assert.Equal("Pause listening", vm.ToggleListeningButtonText);
        Assert.Equal("Waiting for a phone", vm.StatusLineText);
    }

    [Fact]
    public void ConnectViewModel_TracksFirstRunGuideAndMissingDriver()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        DateTimeOffset now = new(2026, 1, 1, 12, 0, 0, TimeSpan.Zero);
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);
        bool driverInstalled = false;

        using var vm = new ConnectViewModel(
            status,
            pair,
            store,
            new StepClock(now),
            () => check,
            isDriverInstalled: () => driverInstalled);

        Assert.True(vm.IsDriverMissing);
        Assert.True(vm.ShowFirstRunGuide);

        // Revoked device alone does not hide the first-run guide.
        store.SaveDevice(new TrustedDeviceRecord("dev-revoked", "Old Phone", CreateKey(1), now, now, revoked: true));
        vm.Refresh();
        Assert.True(vm.ShowFirstRunGuide);

        // A paired, non-revoked device hides the guide, and driver installed clears the banner.
        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 8", CreateKey(2), now, now));
        driverInstalled = true;
        vm.Refresh();
        Assert.False(vm.IsDriverMissing);
        Assert.False(vm.ShowFirstRunGuide);
    }

    [Fact]
    public void ConnectViewModel_ClearsStalePairingBannerWhenTrustedPhonesBecomeEmpty()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        DateTimeOffset now = new(2026, 1, 1, 12, 0, 0, TimeSpan.Zero);
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);

        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 8", CreateKey(1), now, now));
        using var vm = new ConnectViewModel(status, pair, store, new StepClock(now), () => check);

        pair.OnWindowOpened(null);
        pair.OnPairingSucceeded("Pixel 8");
        Assert.Equal(PairFlowState.Succeeded, vm.PairFlowState);
        Assert.True(vm.ShowPairingFeedback);
        Assert.Equal("Paired 'Pixel 8'.", vm.PairingStatusMessage);

        Assert.True(store.RevokeDevice("dev-1"));
        vm.Refresh();

        Assert.Equal(PairFlowState.Idle, vm.PairFlowState);
        Assert.False(vm.ShowPairingFeedback);
        Assert.True(vm.ShowFirstRunGuide);
        Assert.DoesNotContain("Paired 'Pixel 8'", vm.PairingStatusMessage, StringComparison.Ordinal);

        int changes = 0;
        pair.Changed += () => changes++;
        pair.Reset();
        Assert.Equal(0, changes);
    }

    [Fact]
    public void ConnectViewModel_AndNetworkCheckViewModel_MatchBadgeStatusLabelAndLinkType()
    {
        var check = new NetworkCheckResult(
            [
                new NetworkAdapterInfo(1, "{1}", "Ethernet 4", "Remote NDIS", "10.176.234.68", NetworkAdapterType.Tether, NetworkCategory.Public, true),
                new NetworkAdapterInfo(2, "{2}", "Wi-Fi 2", "Realtek 802.11n", "10.11.223.163", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
                new NetworkAdapterInfo(3, "{3}", "Bluetooth Network Connection", "Bluetooth Device (Personal Area Network)", "10.100.61.164", NetworkAdapterType.BluetoothTether, NetworkCategory.Private, true),
                new NetworkAdapterInfo(4, "{4}", "Ethernet", "Realtek GbE", "192.168.1.5", NetworkAdapterType.Ethernet, NetworkCategory.Public, true),
            ],
            WifiPowerSaveState.MaximumPerformance,
            WifiBand.Band24GHz,
            []);

        var netVm = new NetworkCheckViewModel(() => check, getAllowPublic: () => false, checkFirewallRule: () => true);
        netVm.Refresh();

        using var connectVm = new ConnectViewModel(
            new StatusViewModel(),
            new PairViewModel(),
            new InMemoryTrustedStore(),
            runNetworkCheck: () => check,
            getAllowPublic: () => false);

        Assert.Equal(netVm.Adapters.Count, connectVm.NetworkRows.Count);
        for (int i = 0; i < netVm.Adapters.Count; i++)
        {
            Assert.Equal(netVm.Adapters[i].Name, connectVm.NetworkRows[i].Name);
            Assert.Equal(netVm.Adapters[i].LinkType, connectVm.NetworkRows[i].LinkType);
            Assert.Equal(netVm.Adapters[i].Status, connectVm.NetworkRows[i].Status);
            Assert.Equal(netVm.Adapters[i].StatusLabel, connectVm.NetworkRows[i].StatusTag);
        }

        Assert.Equal("USB tethering", connectVm.NetworkRows[0].LinkType);
        Assert.Equal(NetworkAdapterStatus.Ready, connectVm.NetworkRows[0].Status);
        Assert.Equal("Wi-Fi", connectVm.NetworkRows[1].LinkType);
        Assert.Equal(NetworkAdapterStatus.Usable, connectVm.NetworkRows[1].Status);
        Assert.Equal("Bluetooth tethering", connectVm.NetworkRows[2].LinkType);
        Assert.Equal(NetworkAdapterStatus.Ready, connectVm.NetworkRows[2].Status);
        Assert.Equal(NetworkAdapterStatus.NeedsFix, connectVm.NetworkRows[3].Status);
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
    public void DevicesViewModel_TracksTrustedDevicesLastSeenLinkAndRemoveConfirmationFlow()
    {
        var store = new InMemoryTrustedStore();
        DateTimeOffset now = new(2026, 1, 1, 12, 0, 0, TimeSpan.Zero);
        var clock = new StepClock(now);
        store.SaveDevice(new TrustedDeviceRecord("dev-1", "Pixel 8", CreateKey(1), now.AddDays(-2), now.AddMinutes(-10)));
        store.SaveDevice(new TrustedDeviceRecord("dev-2", "Old Tablet", CreateKey(2), now.AddDays(-5), now.AddHours(-3), revoked: true));

        var vm = new DevicesViewModel(
            store,
            clock,
            id => id == "dev-1" ? "Connected" : "Paired");

        Assert.Single(vm.TrustedDevices);
        Assert.Equal("Pixel 8", vm.TrustedDevices[0].DisplayName);
        Assert.Equal("10 min ago", vm.TrustedDevices[0].LastSeenText);
        Assert.Equal("Connected", vm.TrustedDevices[0].LinkText);
        Assert.False(vm.HasPendingRemove);
        Assert.False(vm.ConfirmRemove());
        Assert.False(vm.RequestRemove("missing"));
        Assert.False(vm.RequestRemove("dev-2"));

        Assert.True(vm.RequestRemove("dev-1"));
        Assert.True(vm.HasPendingRemove);
        Assert.Equal("dev-1", vm.PendingRemoveDeviceId);
        Assert.Contains("Pixel 8", vm.PendingRemoveConfirmationText, StringComparison.Ordinal);
        Assert.Contains("pair again", vm.PendingRemoveConfirmationText, StringComparison.OrdinalIgnoreCase);

        vm.CancelRemove();
        Assert.False(vm.HasPendingRemove);
        Assert.Single(vm.TrustedDevices);

        Assert.True(vm.RequestRemove("dev-1"));
        Assert.True(vm.ConfirmRemove());
        Assert.False(vm.HasPendingRemove);
        Assert.Empty(vm.TrustedDevices);
        Assert.True(vm.Devices.Single(d => d.DeviceId == "dev-1").Revoked);
    }

    [Fact]
    public void DevicesViewModel_ResolveLinkByDeviceId_DoesNotMatchDuplicateDisplayNames()
    {
        var store = new InMemoryTrustedStore();
        DateTimeOffset now = new(2026, 1, 1, 12, 0, 0, TimeSpan.Zero);
        store.SaveDevice(new TrustedDeviceRecord("dev-1", "SM-G990B2", CreateKey(1), now.AddDays(-2), now.AddMinutes(-10)));
        store.SaveDevice(new TrustedDeviceRecord("dev-2", "SM-G990B2", CreateKey(2), now.AddDays(-1), now.AddMinutes(-1)));

        string connectedDeviceId = "dev-2";
        var vm = new DevicesViewModel(
            store,
            new StepClock(now),
            id => DevicesViewModel.ResolveLinkByDeviceId(id, connectedDeviceId));

        Assert.Equal("Paired", vm.TrustedDevices.Single(d => d.DeviceId == "dev-1").LinkText);
        Assert.Equal("Connected", vm.TrustedDevices.Single(d => d.DeviceId == "dev-2").LinkText);
        Assert.Equal("Paired", DevicesViewModel.ResolveLinkByDeviceId("dev-1", null));
    }

    [Fact]
    public void NetworkCheckViewModel_ClassifiesAdapterStatusesAndAllowPublicToggle()
    {
        bool allowPublic = false;
        WifiBand band = WifiBand.Band5GHz;
        WifiPowerSaveState powerSave = WifiPowerSaveState.MaximumPerformance;

        var adapters = new[]
        {
            new NetworkAdapterInfo(1, "{1}", "Ethernet", "Realtek PCIe", "192.168.1.10", NetworkAdapterType.Ethernet, NetworkCategory.Private, true),
            new NetworkAdapterInfo(2, "{2}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.20", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
            new NetworkAdapterInfo(3, "{3}", "Guest Wi-Fi", "Intel Wi-Fi", "10.0.0.5", NetworkAdapterType.Wifi, NetworkCategory.Public, true),
            new NetworkAdapterInfo(4, "{4}", "USB Tether", "Android RNDIS", "192.168.42.10", NetworkAdapterType.Tether, NetworkCategory.Public, true),
            new NetworkAdapterInfo(5, "{5}", "Offline NIC", "Intel", "172.16.0.1", NetworkAdapterType.Ethernet, NetworkCategory.Private, false),
        };

        var vm = new NetworkCheckViewModel(
            () => new NetworkCheckResult(adapters, powerSave, band, []),
            getAllowPublic: () => allowPublic,
            setAllowPublic: val => allowPublic = val);

        vm.Refresh();

        Assert.Equal(4, vm.Adapters.Count);
        Assert.True(vm.HasPublicAdapter);
        Assert.False(vm.AllowPublic);
        Assert.Contains("Public networks", vm.AllowPublicWarningText, StringComparison.OrdinalIgnoreCase);
        Assert.False(vm.ShowWifiPowerAdvice);
        Assert.Equal(string.Empty, vm.WifiGuidanceText);

        Assert.Equal(NetworkAdapterStatus.Ready, vm.Adapters[0].Status);
        Assert.Equal("Ready", vm.Adapters[0].StatusLabel);
        Assert.False(vm.Adapters[0].CanMakePrivate);

        Assert.Equal(NetworkAdapterStatus.Ready, vm.Adapters[1].Status);
        Assert.Equal("Ready", vm.Adapters[1].StatusLabel);

        Assert.Equal(NetworkAdapterStatus.NeedsFix, vm.Adapters[2].Status);
        Assert.Equal("Needs a fix", vm.Adapters[2].StatusLabel);
        Assert.True(vm.Adapters[2].CanMakePrivate);

        Assert.Equal(NetworkAdapterStatus.Ready, vm.Adapters[3].Status);
        Assert.False(vm.Adapters[3].CanMakePrivate);

        // 2.4 GHz marks working Wi-Fi adapters as Usable with neutral wording
        band = WifiBand.Band24GHz;
        vm.Refresh();
        Assert.Equal(NetworkAdapterStatus.Ready, vm.Adapters[0].Status);
        Assert.Equal(NetworkAdapterStatus.Usable, vm.Adapters[1].Status);
        Assert.Equal("Usable", vm.Adapters[1].StatusLabel);
        Assert.False(vm.Adapters[0].HasNote);
        Assert.Contains("works, but can lag when the band is busy; USB tethering is steadier.", vm.Adapters[1].Note, StringComparison.OrdinalIgnoreCase);
        Assert.Equal(NetworkAdapterStatus.NeedsFix, vm.Adapters[2].Status);
        Assert.Equal("Needs a fix", vm.Adapters[2].StatusLabel);

        // Power saving enabled also marks Wi-Fi as Not recommended even on 5 GHz
        band = WifiBand.Band5GHz;
        powerSave = WifiPowerSaveState.PowerSavingEnabled;
        vm.Refresh();
        Assert.Equal(NetworkAdapterStatus.NotRecommended, vm.Adapters[1].Status);

        // AllowPublic flips Public adapter from Needs a fix to Not recommended
        powerSave = WifiPowerSaveState.MaximumPerformance;
        vm.SetAllowPublic(true);
        Assert.True(allowPublic);
        Assert.True(vm.AllowPublic);
        Assert.Equal(NetworkAdapterStatus.NotRecommended, vm.Adapters[2].Status);
        Assert.Equal("Not recommended", vm.Adapters[2].StatusLabel);
    }

    [Fact]
    public void VirtualAndTunnelAdapters_AreExcludedFromConnectAndIssueCountAndShownInOtherAdaptersWithoutNeedsFix()
    {
        var adapters = new[]
        {
            new NetworkAdapterInfo(1, "{1}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.20", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
            new NetworkAdapterInfo(2, "{2}", "vEthernet (WSL)", "Hyper-V Virtual Ethernet Adapter", "172.25.0.1", NetworkAdapterType.Other, NetworkCategory.Public, true),
            new NetworkAdapterInfo(3, "{3}", "VMware Network Adapter VMnet8", "VMware Virtual Ethernet", "192.168.99.1", NetworkAdapterType.Ethernet, NetworkCategory.Public, true),
        };

        NetworkCheckResult check = NetworkInfo.EvaluateCheck(adapters, WifiPowerSaveState.MaximumPerformance, WifiBand.Band5GHz);
        Assert.Empty(check.Warnings);

        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        using var connectVm = new ConnectViewModel(status, pair, store, new StepClock(DateTimeOffset.UtcNow), () => check);

        Assert.Single(connectVm.NetworkRows);
        Assert.Equal("Wi-Fi", connectVm.NetworkRows[0].Name);

        var networkVm = new NetworkCheckViewModel(() => check);
        networkVm.Refresh();

        Assert.False(networkVm.HasWarnings);
        Assert.Equal(0, networkVm.IssueCount);
        Assert.Equal("No problems found", networkVm.HeadlineText);
        Assert.False(networkVm.HasPublicAdapter);
        Assert.Single(networkVm.Adapters);
        Assert.Equal("Wi-Fi", networkVm.Adapters[0].Name);
        Assert.Equal(2, networkVm.OtherAdapters.Count);
        Assert.All(networkVm.OtherAdapters, row =>
        {
            Assert.NotEqual(NetworkAdapterStatus.NeedsFix, row.Status);
            Assert.NotEqual("Needs a fix", row.StatusLabel);
            Assert.False(row.CanMakePrivate);
        });
    }

    [Fact]
    public void StatusAndConnectViewModels_MapStatusTonesForFooterAndConnectPage()
    {
        var status = new StatusViewModel();
        var pair = new PairViewModel();
        var store = new InMemoryTrustedStore();
        var check = new NetworkCheckResult([], WifiPowerSaveState.Unknown, WifiBand.Unknown, []);
        bool driverInstalled = true;

        using var connect = new ConnectViewModel(
            status,
            pair,
            store,
            new StepClock(DateTimeOffset.UtcNow),
            () => check,
            isDriverInstalled: () => driverInstalled);

        // Paused (Idle) -> neutral grey on both
        Assert.Equal(StatusTone.Neutral, status.GetStatusTone(connect.IsDriverMissing));
        Assert.Equal(StatusTone.Neutral, connect.StatusTone);

        // Listening -> green in footer ("Listening"), neutral grey on Connect ("Waiting for a phone")
        status.UpdateRuntime(HostRuntimeState.Listening, "0.0.0.0:26760", null, null);
        Assert.Equal(StatusTone.Success, status.GetStatusTone(connect.IsDriverMissing));
        Assert.Equal(StatusTone.Neutral, connect.StatusTone);

        // Connected -> green on both
        status.UpdateRuntime(HostRuntimeState.Connected, "0.0.0.0:26760", "Pixel 8", null, "192.168.1.42:54321");
        Assert.Equal(StatusTone.Success, status.GetStatusTone(connect.IsDriverMissing));
        Assert.Equal(StatusTone.Success, connect.StatusTone);

        // Needs attention: port in use -> warning amber on both
        status.UpdateRuntime(HostRuntimeState.Error, null, null, "Only one usage of each socket address (protocol/network address/port) is normally permitted.");
        Assert.Equal(StatusTone.Warning, status.GetStatusTone(connect.IsDriverMissing));
        Assert.Equal(StatusTone.Warning, connect.StatusTone);

        // Real error -> red on both
        status.UpdateRuntime(HostRuntimeState.Error, null, null, "Unexpected transport failure.");
        Assert.Equal(StatusTone.Error, status.GetStatusTone(connect.IsDriverMissing));
        Assert.Equal(StatusTone.Error, connect.StatusTone);

        // Needs attention: missing driver -> warning amber on both when not connected
        status.UpdateRuntime(HostRuntimeState.Listening, "0.0.0.0:26760", null, null);
        driverInstalled = false;
        connect.Refresh();
        Assert.Equal(StatusTone.Warning, status.GetStatusTone(connect.IsDriverMissing));
        Assert.Equal(StatusTone.Warning, connect.StatusTone);
    }

    [Fact]
    public void NetworkCheckViewModel_CountsOnlyNeedsFixAdaptersAndTracksFirewallRuleState()
    {
        bool firewallExists = false;
        var adapters = new[]
        {
            new NetworkAdapterInfo(1, "{1}", "Ethernet", "Realtek PCIe", "192.168.1.10", NetworkAdapterType.Ethernet, NetworkCategory.Private, true),
            new NetworkAdapterInfo(2, "{2}", "Wi-Fi", "Intel Wi-Fi", "192.168.1.20", NetworkAdapterType.Wifi, NetworkCategory.Private, true),
            new NetworkAdapterInfo(3, "{3}", "Guest Wi-Fi", "Intel Wi-Fi", "10.0.0.5", NetworkAdapterType.Wifi, NetworkCategory.Public, true),
        };

        // 2.4 GHz + power saving makes Wi-Fi NotRecommended, but only Guest Wi-Fi is NeedsFix.
        var check = new NetworkCheckResult(adapters, WifiPowerSaveState.PowerSavingEnabled, WifiBand.Band24GHz, ["warning"]);
        var vm = new NetworkCheckViewModel(
            () => check,
            checkFirewallRule: () => firewallExists);

        vm.Refresh();
        Assert.Equal(1, vm.IssueCount);
        Assert.Equal("1 adapter needs a fix.", vm.HeadlineText);
        Assert.False(vm.HasFirewallRule);
        Assert.Equal("Rule missing", vm.FirewallStatusText);
        Assert.True(vm.ShowCreateFirewallButton);

        // When AllowPublic is enabled, 0 adapters are NeedsFix -> "No problems found", and firewall rule present hides button.
        firewallExists = true;
        var vmReady = new NetworkCheckViewModel(
            () => check,
            getAllowPublic: () => true,
            checkFirewallRule: () => firewallExists);
        vmReady.Refresh();

        Assert.Equal(0, vmReady.IssueCount);
        Assert.Equal("No problems found", vmReady.HeadlineText);
        Assert.True(vmReady.HasFirewallRule);
        Assert.Equal("Allowed on private networks", vmReady.FirewallStatusText);
        Assert.False(vmReady.ShowCreateFirewallButton);

        // 2.4 GHz note is attached only to the Wi-Fi adapter row, not Ethernet.
        Assert.False(vm.Adapters[0].HasNote);
        Assert.True(vm.Adapters[1].HasNote);
        Assert.Contains("2.4 GHz", vm.Adapters[1].Note);

        // Wi-Fi power-saving advice is shown only when power saving is not Maximum Performance.
        Assert.True(vm.ShowWifiPowerAdvice);
        Assert.NotEmpty(vm.WifiGuidanceText);

        var maxPerfCheck = new NetworkCheckResult(adapters, WifiPowerSaveState.MaximumPerformance, WifiBand.Band5GHz, []);
        var vmMaxPerf = new NetworkCheckViewModel(() => maxPerfCheck, checkFirewallRule: () => true);
        vmMaxPerf.Refresh();
        Assert.False(vmMaxPerf.ShowWifiPowerAdvice);
        Assert.Equal(string.Empty, vmMaxPerf.WifiGuidanceText);
        Assert.False(vmMaxPerf.Adapters[1].HasNote);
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

    [Fact]
    public void LiveInputVisualizerViewModel_ReadsSnapshotsLightbarAndRumble()
    {
        var snapshot = new LiveTelemetrySnapshot(
            new PadState(PadButtons.A | PadButtons.RB | PadButtons.DUp, 16383, -16384, -32768, 32767, 128, 255),
            new MotionSample(0, 0, 0, 4096, 0, 0, ProtocolConstants.MotionFlagValid, 1234),
            new PadFeedback(200, 100, 12, 34, 255, HasLightbar: true));
        VirtualControllerType controllerType = VirtualControllerType.Xbox360;
        int rumbleCalls = 0;
        bool rumbleResult = true;
        var timer = new FakeVisualizerTimer();

        using var vm = new LiveInputVisualizerViewModel(
            () => snapshot,
            () => controllerType,
            () =>
            {
                rumbleCalls++;
                return rumbleResult;
            },
            timer);

        vm.Sample();

        Assert.InRange(vm.LeftStickX, 0.49, 0.51);
        Assert.InRange(vm.LeftStickY, -0.51, -0.49);
        Assert.Equal(-1.0, vm.RightStickX, 3);
        Assert.Equal(1.0, vm.RightStickY, 3);
        Assert.Equal(128, vm.LeftTriggerByte);
        Assert.Equal(255, vm.RightTriggerByte);
        Assert.InRange(vm.LeftTriggerFraction, 0.50, 0.51);
        Assert.Equal(1.0, vm.RightTriggerFraction, 3);

        Assert.True(vm.IsPressed(PadButtons.A));
        Assert.True(vm.IsPressed(PadButtons.RB));
        Assert.True(vm.IsPressed(PadButtons.DUp));
        Assert.False(vm.IsPressed(PadButtons.B));

        Assert.True(vm.IsMotionActive);
        Assert.Equal(1.0, vm.TiltY, 3);

        // Xbox 360 hides lightbar swatch.
        Assert.False(vm.ShowLightbarSwatch);

        // DualShock 4 shows lightbar swatch with RGB values.
        controllerType = VirtualControllerType.DualShock4;
        vm.Sample();
        Assert.True(vm.ShowLightbarSwatch);
        Assert.True(vm.HasLightbarColor);
        Assert.Equal(12, vm.LightbarR);
        Assert.Equal(34, vm.LightbarG);
        Assert.Equal(255, vm.LightbarB);
        Assert.Equal("RGB(12, 34, 255)", vm.LightbarHexText);

        // Clearing motion valid flag hides tilt activity.
        snapshot = snapshot with { Motion = default };
        vm.Sample();
        Assert.False(vm.IsMotionActive);
        Assert.Equal(0.0, vm.TiltX);
        Assert.Equal(0.0, vm.TiltY);

        Assert.True(vm.TriggerTestRumble());
        Assert.Equal(1, rumbleCalls);
        Assert.Contains("200 ms", vm.RumbleStatusText);

        rumbleResult = false;
        Assert.False(vm.TriggerTestRumble());
        Assert.Equal(2, rumbleCalls);
        Assert.Contains("not connected", vm.RumbleStatusText, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public void LiveInputVisualizerViewModel_ReportsGuidePressed()
    {
        var snapshot = new LiveTelemetrySnapshot(
            new PadState(PadButtons.Guide, 0, 0, 0, 0, 0, 0),
            default,
            default);

        using var vm = new LiveInputVisualizerViewModel(
            () => snapshot,
            () => VirtualControllerType.Xbox360,
            () => true);

        Assert.False(vm.IsGuidePressed);
        vm.Sample();
        Assert.True(vm.IsGuidePressed);
        Assert.True(vm.IsPressed(PadButtons.Guide));
    }

    [Fact]
    public void LiveInputVisualizerViewModel_TimerRunsOnlyWhenWindowOpenConnectedAndExpanded()
    {
        var timer = new FakeVisualizerTimer();
        int samples = 0;

        using var vm = new LiveInputVisualizerViewModel(
            () =>
            {
                samples++;
                return default;
            },
            () => VirtualControllerType.Xbox360,
            () => true,
            timer);

        Assert.False(timer.IsRunning);

        // Only all four true starts the timer.
        vm.SetWindowVisible(true);
        Assert.False(timer.IsRunning);

        vm.SetConnected(true);
        Assert.False(timer.IsRunning);

        vm.SetExpanded(true);
        Assert.False(timer.IsRunning);

        vm.SetOnSettingsPage(true);
        Assert.True(timer.IsRunning);
        Assert.Equal(1, timer.StartCount);
        Assert.Equal(1, samples);

        timer.RaiseTick();
        Assert.Equal(2, samples);

        // Leaving Settings page stops the timer immediately.
        vm.SetOnSettingsPage(false);
        Assert.False(timer.IsRunning);
        Assert.Equal(1, timer.StopCount);

        // Returning to Settings page restarts it.
        vm.SetOnSettingsPage(true);
        Assert.True(timer.IsRunning);
        Assert.Equal(2, timer.StartCount);

        // Hiding the window stops the timer immediately.
        vm.SetWindowVisible(false);
        Assert.False(timer.IsRunning);
        Assert.Equal(2, timer.StopCount);

        // Showing again restarts it.
        vm.SetWindowVisible(true);
        Assert.True(timer.IsRunning);
        Assert.Equal(3, timer.StartCount);

        // Disconnecting stops it immediately.
        vm.SetConnected(false);
        Assert.False(timer.IsRunning);

        vm.SetConnected(true);
        Assert.True(timer.IsRunning);

        // Collapsing stops it immediately.
        vm.SetExpanded(false);
        Assert.False(timer.IsRunning);

        vm.SetExpanded(true);
        Assert.True(timer.IsRunning);

        // Disposing (window closed) stops and disposes the timer.
        vm.Dispose();
        Assert.False(timer.IsRunning);
        Assert.True(timer.IsDisposed);
    }

    private sealed class FakeVisualizerTimer : IVisualizerTimer
    {
        public event EventHandler? Tick;
        public bool IsRunning { get; private set; }
        public bool IsDisposed { get; private set; }
        public int StartCount { get; private set; }
        public int StopCount { get; private set; }

        public void Start()
        {
            IsRunning = true;
            StartCount++;
        }

        public void Stop()
        {
            IsRunning = false;
            StopCount++;
        }

        public void RaiseTick() => Tick?.Invoke(this, EventArgs.Empty);

        public void Dispose()
        {
            Stop();
            IsDisposed = true;
        }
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
