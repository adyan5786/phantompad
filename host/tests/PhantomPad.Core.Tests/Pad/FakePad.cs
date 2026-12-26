using PhantomPad.Core.Motion;
using PhantomPad.Core.Pad;

namespace PhantomPad.Core.Tests.Pad;

public sealed class FakePad : IVirtualPad
{
    private readonly List<PadState> _submissions = new();
    private readonly List<MotionSample> _motionSubmissions = new();

    public bool IsPlugged { get; private set; }

    public PadError? PlugError { get; set; }

    public IReadOnlyList<PadState> Submissions => _submissions;

    public IReadOnlyList<MotionSample> MotionSubmissions => _motionSubmissions;

    public event Action<byte, byte>? Rumble;

    public event Action<PadFeedback>? Feedback;

    public PadResult Plug()
    {
        if (PlugError is { } error)
        {
            return PadResult.Fail(error);
        }

        IsPlugged = true;
        return PadResult.Ok();
    }

    public void Unplug()
    {
        IsPlugged = false;
    }

    public PadResult Submit(in PadState state)
    {
        if (!IsPlugged)
        {
            return PadResult.Fail(PadError.NotPlugged);
        }

        _submissions.Add(state);
        return PadResult.Ok();
    }

    public void SubmitMotion(in MotionSample sample)
    {
        _motionSubmissions.Add(sample);
    }

    public void RaiseRumble(byte large, byte small)
    {
        Rumble?.Invoke(large, small);
    }

    public void RaiseFeedback(PadFeedback feedback)
    {
        Feedback?.Invoke(feedback);
    }

    public void Dispose()
    {
        Unplug();
    }
}
