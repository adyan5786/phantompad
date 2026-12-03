using System.Runtime.InteropServices;
using PhantomPad.Core.Pad;

namespace PhantomPad.Windows.Tests.Pad;

internal static class XInputNative
{
    internal const uint ErrorSuccess = 0;
    internal const uint ErrorDeviceNotConnected = 1167;
    internal const uint MaxUsers = 4;

    [DllImport("xinput1_4.dll", ExactSpelling = true)]
    internal static extern uint XInputGetState(uint dwUserIndex, out XInputState pState);

    internal static ushort ToXInputButtons(PadButtons buttons)
    {
        ushort mask = 0;
        if ((buttons & PadButtons.DUp) != 0) mask |= 0x0001;
        if ((buttons & PadButtons.DDown) != 0) mask |= 0x0002;
        if ((buttons & PadButtons.DLeft) != 0) mask |= 0x0004;
        if ((buttons & PadButtons.DRight) != 0) mask |= 0x0008;
        if ((buttons & PadButtons.Start) != 0) mask |= 0x0010;
        if ((buttons & PadButtons.Back) != 0) mask |= 0x0020;
        if ((buttons & PadButtons.LStick) != 0) mask |= 0x0040;
        if ((buttons & PadButtons.RStick) != 0) mask |= 0x0080;
        if ((buttons & PadButtons.LB) != 0) mask |= 0x0100;
        if ((buttons & PadButtons.RB) != 0) mask |= 0x0200;
        if ((buttons & PadButtons.A) != 0) mask |= 0x1000;
        if ((buttons & PadButtons.B) != 0) mask |= 0x2000;
        if ((buttons & PadButtons.X) != 0) mask |= 0x4000;
        if ((buttons & PadButtons.Y) != 0) mask |= 0x8000;
        return mask;
    }

    internal static bool MatchesState(in XInputGamepad gamepad, in PadState expected) =>
        gamepad.Buttons == ToXInputButtons(expected.Buttons) &&
        gamepad.LeftTrigger == expected.LeftTrigger &&
        gamepad.RightTrigger == expected.RightTrigger &&
        gamepad.ThumbLX == expected.LeftX &&
        gamepad.ThumbLY == expected.LeftY &&
        gamepad.ThumbRX == expected.RightX &&
        gamepad.ThumbRY == expected.RightY;
}

[StructLayout(LayoutKind.Sequential)]
internal struct XInputState
{
    public uint PacketNumber;
    public XInputGamepad Gamepad;
}

[StructLayout(LayoutKind.Sequential)]
internal struct XInputGamepad
{
    public ushort Buttons;
    public byte LeftTrigger;
    public byte RightTrigger;
    public short ThumbLX;
    public short ThumbLY;
    public short ThumbRX;
    public short ThumbRY;
}
