using PhantomPad.Core.Motion;

namespace PhantomPad.Core.Pad;

public interface IVirtualPad : IDisposable
{
    bool IsPlugged { get; }

    event Action<byte, byte>? Rumble;

    event Action<PadFeedback>? Feedback { add { } remove { } }

    PadResult Plug();

    void Unplug();

    /// <summary>Submits pad state to the virtual device. Must be allocation-free.</summary>
    PadResult Submit(in PadState state);

    /// <summary>Submits a raw motion sample to motion-capable virtual devices (no-op for Xbox 360).</summary>
    void SubmitMotion(in MotionSample sample) { }
}
