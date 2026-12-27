using System.Runtime.InteropServices;
using PhantomPad.Core.PcInput;
using PhantomPad.Core.Protocol;

namespace PhantomPad.Windows.PcInput;

public sealed class WindowsPcInputSink : IPcInputSink
{
    public const uint InputMouse = 0;
    public const uint InputKeyboard = 1;

    public const uint KeyEventFExtendedKey = 0x0001;
    public const uint KeyEventFKeyUp = 0x0002;

    public const uint MouseEventFMove = 0x0001;
    public const uint MouseEventFLeftDown = 0x0002;
    public const uint MouseEventFLeftUp = 0x0004;
    public const uint MouseEventFRightDown = 0x0008;
    public const uint MouseEventFRightUp = 0x0010;
    public const uint MouseEventFMiddleDown = 0x0020;
    public const uint MouseEventFMiddleUp = 0x0040;
    public const uint MouseEventFXDown = 0x0080;
    public const uint MouseEventFXUp = 0x0100;
    public const uint MouseEventFWheel = 0x0800;
    public const uint MouseEventFHWheel = 0x1000;

    public const uint XButton1 = 0x0001;
    public const uint XButton2 = 0x0002;

    private const ushort VkLButton = 0x01;
    private const ushort VkBack = 0x08;
    private const ushort VkTab = 0x09;
    private const ushort VkReturn = 0x0D;
    private const ushort VkEscape = 0x1B;
    private const ushort VkSpace = 0x20;
    private const ushort VkPrior = 0x21;
    private const ushort VkNext = 0x22;
    private const ushort VkEnd = 0x23;
    private const ushort VkHome = 0x24;
    private const ushort VkLeft = 0x25;
    private const ushort VkUp = 0x26;
    private const ushort VkRight = 0x27;
    private const ushort VkDown = 0x28;
    private const ushort VkInsert = 0x2D;
    private const ushort VkDelete = 0x2E;
    private const ushort VkLWin = 0x5B;
    private const ushort VkRWin = 0x5C;
    private const ushort VkF1 = 0x70;
    private const ushort VkLShift = 0xA0;
    private const ushort VkRShift = 0xA1;
    private const ushort VkLControl = 0xA2;
    private const ushort VkRControl = 0xA3;
    private const ushort VkLMenu = 0xA4;
    private const ushort VkRMenu = 0xA5;
    private const ushort VkVolumeMute = 0xAD;
    private const ushort VkVolumeDown = 0xAE;
    private const ushort VkVolumeUp = 0xAF;
    private const ushort VkMediaNextTrack = 0xB0;
    private const ushort VkMediaPrevTrack = 0xB1;
    private const ushort VkMediaStop = 0xB2;
    private const ushort VkMediaPlayPause = 0xB3;

    public delegate uint SendInputDelegate(ReadOnlySpan<Input> inputs);

    private readonly SendInputDelegate _sendInput;
    private readonly object _gate = new();
    private readonly HashSet<ushort> _heldVirtualKeys = new(16);
    private MouseButtons _heldMouseButtons;

    public WindowsPcInputSink() : this(NativeSendInput)
    {
    }

    public WindowsPcInputSink(SendInputDelegate sendInput)
    {
        ArgumentNullException.ThrowIfNull(sendInput);
        _sendInput = sendInput;
    }

    public void ApplyKeyboard(in KeyboardPayload payload)
    {
        if (!PcInputPolicy.IsAllowedKey(payload.KeyCode))
            return;

        if (!TryMapVirtualKey(payload.KeyCode, out ushort vk, out bool extended))
            return;

        uint extFlag = extended ? KeyEventFExtendedKey : 0;

        if (payload.Action == KeyboardAction.Down)
        {
            lock (_gate) _heldVirtualKeys.Add(vk);
            Span<Input> inputs = [MakeKeyInput(vk, extFlag)];
            _sendInput(inputs);
        }
        else if (payload.Action == KeyboardAction.Up)
        {
            lock (_gate) _heldVirtualKeys.Remove(vk);
            Span<Input> inputs = [MakeKeyInput(vk, extFlag | KeyEventFKeyUp)];
            _sendInput(inputs);
        }
        else if (payload.Action == KeyboardAction.Tap)
        {
            Span<Input> inputs =
            [
                MakeKeyInput(vk, extFlag),
                MakeKeyInput(vk, extFlag | KeyEventFKeyUp),
            ];
            _sendInput(inputs);
        }
    }

    public void ApplyMouse(in MousePayload payload)
    {
        MouseButtons pressed;
        MouseButtons released;
        lock (_gate)
        {
            PcInputRouter.ComputeMouseTransitions(_heldMouseButtons, payload.Buttons, out pressed, out released);
            _heldMouseButtons = payload.Buttons;
        }

        Span<Input> inputs = stackalloc Input[12];
        int count = 0;

        if (payload.Dx != 0 || payload.Dy != 0)
            inputs[count++] = MakeMouseInput(payload.Dx, payload.Dy, 0, MouseEventFMove);

        if (payload.WheelY != 0)
            inputs[count++] = MakeMouseInput(0, 0, unchecked((uint)payload.WheelY), MouseEventFWheel);

        if (payload.WheelX != 0)
            inputs[count++] = MakeMouseInput(0, 0, unchecked((uint)payload.WheelX), MouseEventFHWheel);

        count += WriteMouseButtonEvents(inputs[count..], released, isDown: false);
        count += WriteMouseButtonEvents(inputs[count..], pressed, isDown: true);

        if (count > 0)
            _sendInput(inputs[..count]);
    }

    public void ReleaseAll()
    {
        ushort[] keysToRelease;
        MouseButtons buttonsToRelease;
        lock (_gate)
        {
            keysToRelease = _heldVirtualKeys.Count == 0 ? [] : [.. _heldVirtualKeys];
            _heldVirtualKeys.Clear();
            buttonsToRelease = _heldMouseButtons;
            _heldMouseButtons = MouseButtons.None;
        }

        if (keysToRelease.Length == 0 && buttonsToRelease == MouseButtons.None)
            return;

        int maxInputs = keysToRelease.Length + 5;
        Input[] inputs = new Input[maxInputs];
        int count = 0;

        foreach (ushort vk in keysToRelease)
            inputs[count++] = MakeKeyInput(vk, KeyEventFKeyUp | (IsExtendedVk(vk) ? KeyEventFExtendedKey : 0));

        count += WriteMouseButtonEvents(inputs.AsSpan(count), buttonsToRelease, isDown: false);

        if (count > 0)
            _sendInput(inputs.AsSpan(0, count));
    }

    public static bool TryMapVirtualKey(PcKeyCode keyCode, out ushort vk, out bool extended)
    {
        extended = false;

        if (keyCode is >= PcKeyCode.A and <= PcKeyCode.Z)
        {
            vk = (ushort)('A' + (keyCode - PcKeyCode.A));
            return true;
        }

        if (keyCode is >= PcKeyCode.Digit0 and <= PcKeyCode.Digit9)
        {
            vk = (ushort)('0' + (keyCode - PcKeyCode.Digit0));
            return true;
        }

        if (keyCode is >= PcKeyCode.F1 and <= PcKeyCode.F12)
        {
            vk = (ushort)(VkF1 + (keyCode - PcKeyCode.F1));
            return true;
        }

        (vk, extended) = keyCode switch
        {
            PcKeyCode.Escape => (VkEscape, false),
            PcKeyCode.Enter => (VkReturn, false),
            PcKeyCode.Tab => (VkTab, false),
            PcKeyCode.Space => (VkSpace, false),
            PcKeyCode.Backspace => (VkBack, false),
            PcKeyCode.Delete => (VkDelete, true),
            PcKeyCode.Insert => (VkInsert, true),
            PcKeyCode.Home => (VkHome, true),
            PcKeyCode.End => (VkEnd, true),
            PcKeyCode.PageUp => (VkPrior, true),
            PcKeyCode.PageDown => (VkNext, true),
            PcKeyCode.ArrowUp => (VkUp, true),
            PcKeyCode.ArrowDown => (VkDown, true),
            PcKeyCode.ArrowLeft => (VkLeft, true),
            PcKeyCode.ArrowRight => (VkRight, true),
            PcKeyCode.ControlLeft => (VkLControl, false),
            PcKeyCode.ControlRight => (VkRControl, true),
            PcKeyCode.ShiftLeft => (VkLShift, false),
            PcKeyCode.ShiftRight => (VkRShift, false),
            PcKeyCode.AltLeft => (VkLMenu, false),
            PcKeyCode.AltRight => (VkRMenu, true),
            PcKeyCode.MetaLeft => (VkLWin, true),
            PcKeyCode.MetaRight => (VkRWin, true),
            PcKeyCode.VolumeMute => (VkVolumeMute, true),
            PcKeyCode.VolumeDown => (VkVolumeDown, true),
            PcKeyCode.VolumeUp => (VkVolumeUp, true),
            PcKeyCode.MediaPlayPause => (VkMediaPlayPause, true),
            PcKeyCode.MediaStop => (VkMediaStop, true),
            PcKeyCode.MediaNext => (VkMediaNextTrack, true),
            PcKeyCode.MediaPrev => (VkMediaPrevTrack, true),
            _ => ((ushort)0, false),
        };

        return vk != 0;
    }

    private static bool IsExtendedVk(ushort vk) => vk is
        VkDelete or VkInsert or VkHome or VkEnd or VkPrior or VkNext or
        VkUp or VkDown or VkLeft or VkRight or
        VkRControl or VkRMenu or VkLWin or VkRWin or
        VkVolumeMute or VkVolumeDown or VkVolumeUp or
        VkMediaPlayPause or VkMediaStop or VkMediaNextTrack or VkMediaPrevTrack;

    private static int WriteMouseButtonEvents(Span<Input> dest, MouseButtons buttons, bool isDown)
    {
        int count = 0;
        if ((buttons & MouseButtons.Left) != 0)
            dest[count++] = MakeMouseInput(0, 0, 0, isDown ? MouseEventFLeftDown : MouseEventFLeftUp);
        if ((buttons & MouseButtons.Right) != 0)
            dest[count++] = MakeMouseInput(0, 0, 0, isDown ? MouseEventFRightDown : MouseEventFRightUp);
        if ((buttons & MouseButtons.Middle) != 0)
            dest[count++] = MakeMouseInput(0, 0, 0, isDown ? MouseEventFMiddleDown : MouseEventFMiddleUp);
        if ((buttons & MouseButtons.Back) != 0)
            dest[count++] = MakeMouseInput(0, 0, XButton1, isDown ? MouseEventFXDown : MouseEventFXUp);
        if ((buttons & MouseButtons.Forward) != 0)
            dest[count++] = MakeMouseInput(0, 0, XButton2, isDown ? MouseEventFXDown : MouseEventFXUp);
        return count;
    }

    private static Input MakeKeyInput(ushort vk, uint flags) => new()
    {
        Type = InputKeyboard,
        Data = new InputUnion
        {
            Keyboard = new KeyboardInput
            {
                Vk = vk,
                Flags = flags,
            },
        },
    };

    private static Input MakeMouseInput(int dx, int dy, uint mouseData, uint flags) => new()
    {
        Type = InputMouse,
        Data = new InputUnion
        {
            Mouse = new MouseInput
            {
                Dx = dx,
                Dy = dy,
                MouseData = mouseData,
                Flags = flags,
            },
        },
    };

    private static uint NativeSendInput(ReadOnlySpan<Input> inputs)
    {
        if (inputs.IsEmpty)
            return 0;

        return SendInput((uint)inputs.Length, in MemoryMarshal.GetReference(inputs), Marshal.SizeOf<Input>());
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, in Input pInputs, int cbSize);

    [StructLayout(LayoutKind.Sequential)]
    public struct Input
    {
        public uint Type;
        public InputUnion Data;
    }

    [StructLayout(LayoutKind.Explicit)]
    public struct InputUnion
    {
        [FieldOffset(0)] public MouseInput Mouse;
        [FieldOffset(0)] public KeyboardInput Keyboard;
        [FieldOffset(0)] public HardwareInput Hardware;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct MouseInput
    {
        public int Dx;
        public int Dy;
        public uint MouseData;
        public uint Flags;
        public uint Time;
        public nint ExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct KeyboardInput
    {
        public ushort Vk;
        public ushort Scan;
        public uint Flags;
        public uint Time;
        public nint ExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct HardwareInput
    {
        public uint Msg;
        public ushort ParamL;
        public ushort ParamH;
    }
}
