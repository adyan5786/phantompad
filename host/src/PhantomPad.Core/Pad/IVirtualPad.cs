namespace PhantomPad.Core.Pad;

public interface IVirtualPad : IDisposable
{
    bool IsPlugged { get; }

    event Action<byte, byte>? Rumble;

    PadResult Plug();

    void Unplug();

    /// <summary>Submits pad state to the virtual device. Must be allocation-free.</summary>
    PadResult Submit(in PadState state);
}
