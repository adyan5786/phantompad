using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.PcInput;

public sealed class PcInputRouter
{
    private readonly IPcInputSink _sink;
    private readonly object _gate = new();
    private readonly HashSet<PcKeyCode> _heldKeys = new(16);
    private MouseButtons _heldMouseButtons;
    private bool _enabled = true;
    private long _epoch;
    private ulong _lastAppliedMouseCounter;

    public PcInputRouter(IPcInputSink sink)
    {
        ArgumentNullException.ThrowIfNull(sink);
        _sink = sink;
    }

    public bool IsEnabled
    {
        get { lock (_gate) return _enabled; }
    }

    public long Epoch
    {
        get { lock (_gate) return _epoch; }
    }

    public int HeldKeyCount
    {
        get { lock (_gate) return _heldKeys.Count; }
    }

    public MouseButtons HeldMouseButtons
    {
        get { lock (_gate) return _heldMouseButtons; }
    }

    public void SetEnabled(bool enabled)
    {
        lock (_gate)
        {
            if (_enabled == enabled)
                return;

            _enabled = enabled;
            if (!enabled)
            {
                _epoch++;
                _heldKeys.Clear();
                _heldMouseButtons = MouseButtons.None;
                _lastAppliedMouseCounter = 0;
                _sink.ReleaseAll();
            }
        }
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

    public bool ApplyKeyboard(in KeyboardPayload payload) =>
        ApplyKeyboardCore(in payload, expectedEpoch: null);

    public bool ApplyKeyboard(in KeyboardPayload payload, long expectedEpoch) =>
        ApplyKeyboardCore(in payload, expectedEpoch);

    private bool ApplyKeyboardCore(in KeyboardPayload payload, long? expectedEpoch)
    {
        if ((byte)payload.Action > (byte)KeyboardAction.Up ||
            ((byte)payload.Modifiers & ~ProtocolConstants.ValidKeyboardModifiersMask) != 0 ||
            !PcInputPolicy.IsAllowedKey(payload.KeyCode))
        {
            return false;
        }

        lock (_gate)
        {
            if (!_enabled || (expectedEpoch.HasValue && _epoch != expectedEpoch.Value))
                return false;

            if (payload.Action == KeyboardAction.Up)
            {
                _heldKeys.Remove(payload.KeyCode);
            }
            else
            {
                if (payload.Action == KeyboardAction.Tap && payload.KeyCode is PcKeyCode.MetaLeft or PcKeyCode.MetaRight)
                    return false;

                KeyboardModifiers effectiveMods = payload.Modifiers | GetHeldModifiersLocked();
                if (PcInputPolicy.IsBlockedCombo(payload.KeyCode, effectiveMods))
                    return false;

                if (payload.Action == KeyboardAction.Down)
                    _heldKeys.Add(payload.KeyCode);
            }

            _sink.ApplyKeyboard(in payload);
            return true;
        }
    }

    public bool ApplyMouse(in MousePayload payload, ulong frameCounter = 0) =>
        ApplyMouseCore(in payload, frameCounter, expectedEpoch: null);

    public bool ApplyMouse(in MousePayload payload, ulong frameCounter, long expectedEpoch) =>
        ApplyMouseCore(in payload, frameCounter, expectedEpoch);

    private bool ApplyMouseCore(in MousePayload payload, ulong frameCounter, long? expectedEpoch)
    {
        if (((byte)payload.Buttons & ~ProtocolConstants.ValidMouseButtonsMask) != 0 ||
            payload.Flags != 0 ||
            payload.Reserved != 0)
        {
            return false;
        }

        lock (_gate)
        {
            if (!_enabled || (expectedEpoch.HasValue && _epoch != expectedEpoch.Value))
                return false;

            if (frameCounter != 0 && frameCounter <= _lastAppliedMouseCounter)
                return false;

            if (frameCounter != 0)
                _lastAppliedMouseCounter = frameCounter;

            _heldMouseButtons = payload.Buttons;
            _sink.ApplyMouse(in payload);
            return true;
        }
    }

    public void ReleaseAll()
    {
        lock (_gate)
        {
            _epoch++;
            _heldKeys.Clear();
            _heldMouseButtons = MouseButtons.None;
            _lastAppliedMouseCounter = 0;
            _sink.ReleaseAll();
        }
    }

    private KeyboardModifiers GetHeldModifiersLocked()
    {
        KeyboardModifiers mods = KeyboardModifiers.None;
        foreach (PcKeyCode key in _heldKeys)
            mods |= PcInputPolicy.KeyCodeToModifier(key);
        return mods;
    }
}
