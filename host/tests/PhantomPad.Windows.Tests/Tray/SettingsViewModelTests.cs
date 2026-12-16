using PhantomPad.App.ViewModels;
using PhantomPad.Core.Motion;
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
        Assert.True(updated.AllowPublic);
        Assert.False(updated.StartWithWindows);
    }
}
