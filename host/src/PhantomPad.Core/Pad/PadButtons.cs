namespace PhantomPad.Core.Pad;

[Flags]
public enum PadButtons : ushort
{
    None = 0,
    A = 1 << 0,
    B = 1 << 1,
    X = 1 << 2,
    Y = 1 << 3,
    LB = 1 << 4,
    RB = 1 << 5,
    Back = 1 << 6,
    Start = 1 << 7,
    LStick = 1 << 8,
    RStick = 1 << 9,
    DUp = 1 << 10,
    DDown = 1 << 11,
    DLeft = 1 << 12,
    DRight = 1 << 13,
    Guide = 1 << 14,
}
