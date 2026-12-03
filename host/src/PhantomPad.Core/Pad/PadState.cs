namespace PhantomPad.Core.Pad;

public readonly record struct PadState(
    PadButtons Buttons,
    short LeftX,
    short LeftY,
    short RightX,
    short RightY,
    byte LeftTrigger,
    byte RightTrigger)
{
    private const PadButtons AllValidButtons =
        PadButtons.A | PadButtons.B | PadButtons.X | PadButtons.Y |
        PadButtons.LB | PadButtons.RB | PadButtons.Back | PadButtons.Start |
        PadButtons.LStick | PadButtons.RStick |
        PadButtons.DUp | PadButtons.DDown | PadButtons.DLeft | PadButtons.DRight |
        PadButtons.Guide;

    public static readonly PadState Neutral = new(PadButtons.None, 0, 0, 0, 0, 0, 0);

    public PadState Normalize() =>
        new(
            Buttons & AllValidButtons,
            ClampAxis(LeftX),
            ClampAxis(LeftY),
            ClampAxis(RightX),
            ClampAxis(RightY),
            LeftTrigger,
            RightTrigger);

    public static PadState Normalize(
        PadButtons buttons,
        int leftX,
        int leftY,
        int rightX,
        int rightY,
        int leftTrigger,
        int rightTrigger) =>
        new(
            buttons & AllValidButtons,
            ClampAxis(leftX),
            ClampAxis(leftY),
            ClampAxis(rightX),
            ClampAxis(rightY),
            ClampTrigger(leftTrigger),
            ClampTrigger(rightTrigger));

    private static short ClampAxis(int value) =>
        (short)Math.Clamp(value, short.MinValue, short.MaxValue);

    private static byte ClampTrigger(int value) =>
        (byte)Math.Clamp(value, byte.MinValue, byte.MaxValue);
}
