using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.PcInput;

public static class PcInputPolicy
{
    public static bool IsAllowedKey(PcKeyCode keyCode) => keyCode switch
    {
        >= PcKeyCode.A and <= PcKeyCode.Z => true,
        >= PcKeyCode.Digit0 and <= PcKeyCode.Digit9 => true,
        >= PcKeyCode.F1 and <= PcKeyCode.F12 => true,
        PcKeyCode.Escape or PcKeyCode.Enter or PcKeyCode.Tab or PcKeyCode.Space => true,
        PcKeyCode.Backspace or PcKeyCode.Delete or PcKeyCode.Insert => true,
        PcKeyCode.Home or PcKeyCode.End or PcKeyCode.PageUp or PcKeyCode.PageDown => true,
        >= PcKeyCode.ArrowUp and <= PcKeyCode.ArrowRight => true,
        >= PcKeyCode.ControlLeft and <= PcKeyCode.MetaRight => true,
        >= PcKeyCode.VolumeMute and <= PcKeyCode.MediaPrev => true,
        _ => false,
    };

    public static bool IsAllowed(in KeyboardPayload payload, KeyboardModifiers heldModifiers = KeyboardModifiers.None)
    {
        if ((byte)payload.Action > (byte)KeyboardAction.Up)
            return false;

        if (((byte)payload.Modifiers & ~ProtocolConstants.ValidKeyboardModifiersMask) != 0)
            return false;

        if (!IsAllowedKey(payload.KeyCode))
            return false;

        if (payload.Action == KeyboardAction.Tap && payload.KeyCode is PcKeyCode.MetaLeft or PcKeyCode.MetaRight)
            return false;

        KeyboardModifiers effectiveModifiers = payload.Modifiers | heldModifiers;
        return !IsBlockedCombo(payload.KeyCode, effectiveModifiers);
    }

    public static bool IsBlockedCombo(PcKeyCode keyCode, KeyboardModifiers modifiers)
    {
        bool ctrl = (modifiers & KeyboardModifiers.Ctrl) != 0;
        bool shift = (modifiers & KeyboardModifiers.Shift) != 0;
        bool alt = (modifiers & KeyboardModifiers.Alt) != 0;
        bool win = (modifiers & KeyboardModifiers.Win) != 0;

        return keyCode switch
        {
            PcKeyCode.Delete when ctrl && alt => true,
            PcKeyCode.L when win => true,
            PcKeyCode.R when win => true,
            PcKeyCode.X when win => true,
            PcKeyCode.Tab when win => true,
            PcKeyCode.F4 when alt => true,
            PcKeyCode.Escape when ctrl => true,
            _ => false,
        };
    }

    public static KeyboardModifiers KeyCodeToModifier(PcKeyCode keyCode) => keyCode switch
    {
        PcKeyCode.ControlLeft or PcKeyCode.ControlRight => KeyboardModifiers.Ctrl,
        PcKeyCode.ShiftLeft or PcKeyCode.ShiftRight => KeyboardModifiers.Shift,
        PcKeyCode.AltLeft or PcKeyCode.AltRight => KeyboardModifiers.Alt,
        PcKeyCode.MetaLeft or PcKeyCode.MetaRight => KeyboardModifiers.Win,
        _ => KeyboardModifiers.None,
    };
}
