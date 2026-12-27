using PhantomPad.Core.Protocol;

namespace PhantomPad.Core.PcInput;

public interface IPcInputSink
{
    void ApplyKeyboard(in KeyboardPayload payload);
    void ApplyMouse(in MousePayload payload);
    void ReleaseAll();
}
