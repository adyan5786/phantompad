namespace PhantomPad.Core.Pad;

public enum VirtualControllerType
{
    Xbox360 = 0,
    DualShock4 = 1,
}

public readonly record struct PadFeedback(
    byte LargeMotor,
    byte SmallMotor,
    byte LightbarR,
    byte LightbarG,
    byte LightbarB,
    bool HasLightbar);

public interface IVirtualPadBackend
{
    string Name { get; }

    PadResult CheckDriverAvailable();

    PadResult<IVirtualPad> CreatePad(VirtualControllerType type);
}
