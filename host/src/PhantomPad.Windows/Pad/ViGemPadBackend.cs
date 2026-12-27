using PhantomPad.Core.Pad;

namespace PhantomPad.Windows.Pad;

public sealed class ViGemPadBackend : IVirtualPadBackend
{
    public string Name => "ViGEmBus";

    public PadResult CheckDriverAvailable() =>
        ViGemPad.IsDriverInstalled()
            ? PadResult.Ok()
            : PadResult.Fail(PadError.DriverMissing);

    public PadResult<IVirtualPad> CreatePad(VirtualControllerType type) =>
        type switch
        {
            VirtualControllerType.Xbox360 => PadResult<IVirtualPad>.Ok(new ViGemPad()),
            VirtualControllerType.DualShock4 => PadResult<IVirtualPad>.Ok(new ViGemDs4Pad()),
            _ => PadResult<IVirtualPad>.Fail(PadError.PlugFailed),
        };
}
