using PhantomPad.App.Pages;
using PhantomPad.App.ViewModels;
using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Windows.Settings;
using Xunit;

namespace PhantomPad.Windows.Tests.Tray;

public sealed class SettingsViewModelTests
{
    [Fact]
    public void SettingsViewModel_ValidatesBoundsAndBuildsSettings()
    {
        var vm = new SettingsViewModel();
        var current = new HostSettings();
        vm.Load(current, startupEnabled: true);

        Assert.Equal(ProtocolConstants.DefaultUdpPort.ToString(), vm.PortText);
        Assert.False(vm.DsuEnabled);
        Assert.Equal(DsuConstants.DefaultPort.ToString(), vm.DsuPortText);
        Assert.False(vm.PcInputEnabled);
        Assert.False(vm.GlobalHotkeysEnabled);
        Assert.True(vm.StartWithWindows);
        Assert.False(vm.AllowPublic);

        vm.PortText = "80";
        Assert.False(vm.TryValidateAndBuild(current, out _, out string? portError));
        Assert.Contains("Port", portError);
        Assert.True(vm.FeedbackIsError);

        vm.PortText = "27000";
        vm.TapHoldMsText = "999";
        Assert.False(vm.TryValidateAndBuild(current, out _, out string? tapError));
        Assert.Contains("Tap hold", tapError);

        vm.TapHoldMsText = "45";
        vm.SuspendGraceSecText = "20";
        vm.IdleGraceSecText = "25";
        vm.LinkLostGraceSecText = "30";
        vm.DsuEnabled = true;
        vm.DsuPortText = "27000";
        Assert.False(vm.TryValidateAndBuild(current, out _, out string? collisionError));
        Assert.Contains("DSU port", collisionError);

        vm.DsuPortText = "26761";
        vm.PcInputEnabled = true;
        vm.GlobalHotkeysEnabled = true;
        vm.AllowPublic = true;
        vm.StartWithWindows = false;

        Assert.True(vm.TryValidateAndBuild(current, out HostSettings updated, out string? noError));
        Assert.Null(noError);
        Assert.Equal((ushort)27000, updated.Port);
        Assert.Equal(45, updated.TapHoldMs);
        Assert.Equal(20, updated.SuspendGraceSec);
        Assert.Equal(25, updated.IdleGraceSec);
        Assert.Equal(30, updated.LinkLostGraceSec);
        Assert.True(updated.DsuEnabled);
        Assert.Equal((ushort)26761, updated.DsuPort);
        Assert.True(updated.PcInputEnabled);
        Assert.True(updated.GlobalHotkeysEnabled);
        Assert.True(updated.AllowPublic);
        Assert.False(updated.StartWithWindows);
    }

    [Fact]
    public void SettingsViewModel_TracksControllerTypeAndDsuPanelVisibility_PreservingDsuEnabled()
    {
        var vm = new SettingsViewModel();
        var current = new HostSettings { DsuEnabled = true };
        vm.Load(current, startupEnabled: false);

        Assert.Equal(VirtualControllerType.Xbox360, vm.ControllerType);
        Assert.False(vm.IsDualShock4Selected);
        Assert.True(vm.ShowDsuPanel);
        Assert.True(vm.DsuEnabled);

        vm.ControllerType = VirtualControllerType.DualShock4;
        Assert.True(vm.IsDualShock4Selected);
        Assert.False(vm.ShowDsuPanel);
        Assert.True(vm.DsuEnabled);

        Assert.True(vm.TryValidateAndBuild(current, out HostSettings updated, out string? error));
        Assert.Null(error);
        Assert.Equal(VirtualControllerType.DualShock4, updated.ControllerType);
        Assert.True(updated.DsuEnabled);

        vm.Load(updated, startupEnabled: false);
        Assert.Equal(VirtualControllerType.DualShock4, vm.ControllerType);
        Assert.False(vm.ShowDsuPanel);
        Assert.True(vm.DsuEnabled);

        vm.ControllerType = VirtualControllerType.Xbox360;
        Assert.True(vm.ShowDsuPanel);
        Assert.True(vm.DsuEnabled);
    }

    [Fact]
    public void SettingsViewModel_ExposesGlobalHotkeyShortcutsAndWarning()
    {
        var vm = new SettingsViewModel();
        var current = new HostSettings();
        vm.Load(current, startupEnabled: false);

        Assert.False(vm.GlobalHotkeysEnabled);
        Assert.Equal(3, vm.GlobalHotkeyShortcuts.Count);
        Assert.Contains(vm.GlobalHotkeyShortcuts, static s => s.GestureText == "Ctrl+Alt+Shift+P");
        Assert.Contains(vm.GlobalHotkeyShortcuts, static s => s.GestureText == "Ctrl+Alt+Shift+C");
        Assert.Contains(vm.GlobalHotkeyShortcuts, static s => s.GestureText == "Ctrl+Alt+Shift+K");
        Assert.Null(vm.GlobalHotkeyWarning);

        int changedCount = 0;
        vm.Changed += () => changedCount++;

        vm.SetGlobalHotkeyWarning("Could not register Ctrl+Alt+Shift+P because another app is using it.");
        Assert.Equal(1, changedCount);
        Assert.NotNull(vm.GlobalHotkeyWarning);

        vm.SetGlobalHotkeyWarning(null);
        Assert.Equal(2, changedCount);
        Assert.Null(vm.GlobalHotkeyWarning);
    }

    [Fact]
    public void MiddleClickAutoScrollController_TogglesDeadzoneVelocityAndCancel()
    {
        var controller = new MiddleClickAutoScrollController(deadzonePx: 8.0, speedFactor: 0.25);
        Assert.False(controller.IsActive);
        Assert.Equal(0.0, controller.ComputeTickDelta());

        // Toggle on at Y=100
        Assert.True(controller.Toggle(100.0));
        Assert.True(controller.IsActive);
        Assert.Equal(100.0, controller.AnchorY);

        // Inside deadzone -> 0
        controller.UpdatePointer(107.0);
        Assert.Equal(0.0, controller.ComputeTickDelta());
        controller.UpdatePointer(93.0);
        Assert.Equal(0.0, controller.ComputeTickDelta());

        // Move down beyond deadzone -> positive scroll delta
        controller.UpdatePointer(128.0); // offset 28, magnitude 20, delta 5
        Assert.Equal(5.0, controller.ComputeTickDelta(), precision: 6);

        // Move up beyond deadzone -> negative scroll delta
        controller.UpdatePointer(60.0); // offset -40, magnitude 32, delta -8
        Assert.Equal(-8.0, controller.ComputeTickDelta(), precision: 6);

        // Extreme offset clamps to MaxDeltaPerTick
        controller.UpdatePointer(500.0);
        Assert.Equal(MiddleClickAutoScrollController.MaxDeltaPerTick, controller.ComputeTickDelta());

        // Second middle-click toggles off
        Assert.False(controller.Toggle(120.0));
        Assert.False(controller.IsActive);
        Assert.Equal(0.0, controller.ComputeTickDelta());

        // Cancel also exits cleanly
        Assert.True(controller.Toggle(200.0));
        controller.UpdatePointer(240.0);
        Assert.True(controller.ComputeTickDelta() > 0.0);
        controller.Cancel();
        Assert.False(controller.IsActive);
        Assert.Equal(0.0, controller.ComputeTickDelta());
    }
}
