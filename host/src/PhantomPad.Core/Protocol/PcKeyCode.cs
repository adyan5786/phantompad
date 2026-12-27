namespace PhantomPad.Core.Protocol;

public enum PcKeyCode : ushort
{
    None = 0x0000,

    A = 0x0001,
    B = 0x0002,
    C = 0x0003,
    D = 0x0004,
    E = 0x0005,
    F = 0x0006,
    G = 0x0007,
    H = 0x0008,
    I = 0x0009,
    J = 0x000A,
    K = 0x000B,
    L = 0x000C,
    M = 0x000D,
    N = 0x000E,
    O = 0x000F,
    P = 0x0010,
    Q = 0x0011,
    R = 0x0012,
    S = 0x0013,
    T = 0x0014,
    U = 0x0015,
    V = 0x0016,
    W = 0x0017,
    X = 0x0018,
    Y = 0x0019,
    Z = 0x001A,

    Digit0 = 0x0020,
    Digit1 = 0x0021,
    Digit2 = 0x0022,
    Digit3 = 0x0023,
    Digit4 = 0x0024,
    Digit5 = 0x0025,
    Digit6 = 0x0026,
    Digit7 = 0x0027,
    Digit8 = 0x0028,
    Digit9 = 0x0029,

    F1 = 0x0030,
    F2 = 0x0031,
    F3 = 0x0032,
    F4 = 0x0033,
    F5 = 0x0034,
    F6 = 0x0035,
    F7 = 0x0036,
    F8 = 0x0037,
    F9 = 0x0038,
    F10 = 0x0039,
    F11 = 0x003A,
    F12 = 0x003B,

    Escape = 0x0040,
    Enter = 0x0041,
    Tab = 0x0042,
    Space = 0x0043,
    Backspace = 0x0044,
    Delete = 0x0045,
    Insert = 0x0046,
    Home = 0x0047,
    End = 0x0048,
    PageUp = 0x0049,
    PageDown = 0x004A,
    CapsLock = 0x004B,
    PrintScreen = 0x004C,

    ArrowUp = 0x0050,
    ArrowDown = 0x0051,
    ArrowLeft = 0x0052,
    ArrowRight = 0x0053,

    Minus = 0x0060,
    Equal = 0x0061,
    BracketLeft = 0x0062,
    BracketRight = 0x0063,
    Backslash = 0x0064,
    Semicolon = 0x0065,
    Quote = 0x0066,
    Backquote = 0x0067,
    Comma = 0x0068,
    Period = 0x0069,
    Slash = 0x006A,

    ControlLeft = 0x0070,
    ControlRight = 0x0071,
    ShiftLeft = 0x0072,
    ShiftRight = 0x0073,
    AltLeft = 0x0074,
    AltRight = 0x0075,
    MetaLeft = 0x0076,
    MetaRight = 0x0077,

    VolumeMute = 0x0080,
    VolumeDown = 0x0081,
    VolumeUp = 0x0082,
    MediaPlayPause = 0x0083,
    MediaStop = 0x0084,
    MediaNext = 0x0085,
    MediaPrev = 0x0086,
}

public static class PcKeyCodeExtensions
{
    public static bool IsDefined(this PcKeyCode keyCode)
    {
        ushort code = (ushort)keyCode;
        return (code >= (ushort)PcKeyCode.A && code <= (ushort)PcKeyCode.Z) ||
               (code >= (ushort)PcKeyCode.Digit0 && code <= (ushort)PcKeyCode.Digit9) ||
               (code >= (ushort)PcKeyCode.F1 && code <= (ushort)PcKeyCode.F12) ||
               (code >= (ushort)PcKeyCode.Escape && code <= (ushort)PcKeyCode.PrintScreen) ||
               (code >= (ushort)PcKeyCode.ArrowUp && code <= (ushort)PcKeyCode.ArrowRight) ||
               (code >= (ushort)PcKeyCode.Minus && code <= (ushort)PcKeyCode.Slash) ||
               (code >= (ushort)PcKeyCode.ControlLeft && code <= (ushort)PcKeyCode.MetaRight) ||
               (code >= (ushort)PcKeyCode.VolumeMute && code <= (ushort)PcKeyCode.MediaPrev);
    }
}
