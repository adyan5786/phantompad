using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Windows.Pad;
using Xunit;

namespace PhantomPad.Windows.Tests.Pad;

[Trait("Category", "Device")]
public sealed class ViGemDs4PadDeviceTests
{
    [DeviceFact]
    public void PlugSubmitMotionAndUnplug_SucceedsCleanly()
    {
        var backend = new ViGemPadBackend();
        Assert.True(backend.CheckDriverAvailable().IsSuccess);

        PadResult<IVirtualPad> created = backend.CreatePad(VirtualControllerType.DualShock4);
        Assert.True(created.IsSuccess);
        using IVirtualPad pad = created.Value!;
        Assert.IsType<ViGemDs4Pad>(pad);

        PadResult plugResult = pad.Plug();
        Assert.True(plugResult.IsSuccess, $"ViGemDs4Pad.Plug() failed: {plugResult.Error}");
        Assert.True(pad.IsPlugged);

        var motion = new MotionSample(
            GyroX: 160,
            GyroY: -320,
            GyroZ: 80,
            AccelX: 0,
            AccelY: 0,
            AccelZ: 4096,
            MotionFlags: ProtocolConstants.MotionFlagValid,
            PhoneTimestampUs: 8000);
        pad.SubmitMotion(in motion);

        var activeState = PadState.Neutral with
        {
            Buttons = PadButtons.A | PadButtons.LB | PadButtons.DUp,
            LeftX = 16000,
            LeftY = -12000,
            RightX = -8000,
            RightY = 8000,
            LeftTrigger = 128,
            RightTrigger = 255,
        };
        Assert.True(pad.Submit(in activeState).IsSuccess);
        Assert.True(pad.Submit(in PadState.Neutral).IsSuccess);

        pad.Unplug();
        Assert.False(pad.IsPlugged);
        Assert.Equal(PadError.NotPlugged, pad.Submit(in PadState.Neutral).Error);
    }
}
