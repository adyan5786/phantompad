using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.PcInput;

public sealed class PcInputRouter
{
    private readonly IPcInputSink _sink;
    private readonly object _gate = new();
    private readonly HashSet<PcKeyCode> _heldKeys = [];
    private MouseButtons _heldMouseButtons;

    public PcInputRouter(IPcInputSink sink)
    {
        ArgumentNullException.ThrowIfNull(sink);
        _sink = sink;
    }

    public int HeldKeyCount
    {
        get { lock (_gate) return _heldKeys.Count; }
    }

    public MouseButtons HeldMouseButtons
    {
        get { lock (_gate) return _heldMouseButtons; }
    }

    public static void ComputeMouseTransitions(
        MouseButtons previous,
        MouseButtons current,
        out MouseButtons pressed,
        out MouseButtons released)
    {
        MouseButtons diff = previous ^ current;
        pressed = diff & current;
        released = diff & previous;
    }

    public bool ApplyKeyboard(in KeyboardPayload payload)
    {
        if ((byte)payload.Action > (byte)KeyboardAction.Up ||
            ((byte)payload.Modifiers & ~ProtocolConstants.ValidKeyboardModifiersMask) != 0 ||
            !PcInputPolicy.IsAllowedKey(payload.KeyCode))
        {
            return false;
        }

        lock (_gate)
        {
            if (payload.Action == KeyboardAction.Up)
            {
                _heldKeys.Remove(payload.KeyCode);
            }
            else
            {
                KeyboardModifiers effectiveMods = payload.Modifiers | GetHeldModifiersLocked();
                if (PcInputPolicy.IsBlockedCombo(payload.KeyCode, effectiveMods))
                    return false;

                if (payload.Action == KeyboardAction.Down)
                    _heldKeys.Add(payload.KeyCode);
            }
        }

        _sink.ApplyKeyboard(in payload);
        return true;
    }

    public bool ApplyMouse(in MousePayload payload)
    {
        if (((byte)payload.Buttons & ~ProtocolConstants.ValidMouseButtonsMask) != 0 ||
            payload.Flags != 0 ||
            payload.Reserved != 0)
        {
            return false;
        }

        lock (_gate)
        {
            _heldMouseButtons = payload.Buttons;
        }

        _sink.ApplyMouse(in payload);
        return true;
    }

    public void ReleaseAll()
    {
        lock (_gate)
        {
            _heldKeys.Clear();
            _heldMouseButtons = MouseButtons.None;
        }

        _sink.ReleaseAll();
    }

    private KeyboardModifiers GetHeldModifiersLocked()
    {
        KeyboardModifiers mods = KeyboardModifiers.None;
        foreach (PcKeyCode key in _heldKeys)
            mods |= PcInputPolicy.KeyCodeToModifier(key);
        return mods;
    }
}
