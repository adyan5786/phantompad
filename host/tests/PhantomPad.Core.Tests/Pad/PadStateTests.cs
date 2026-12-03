using PhantomPad.Core.Pad;
using Xunit;

namespace PhantomPad.Core.Tests.Pad;

public sealed class PadStateTests
{
    [Fact]
    public void Neutral_HasZeroedFieldsAndNoButtons()
    {
        var state = PadState.Neutral;

        Assert.Equal(PadButtons.None, state.Buttons);
        Assert.Equal((short)0, state.LeftX);
        Assert.Equal((short)0, state.LeftY);
        Assert.Equal((short)0, state.RightX);
        Assert.Equal((short)0, state.RightY);
        Assert.Equal((byte)0, state.LeftTrigger);
        Assert.Equal((byte)0, state.RightTrigger);
    }

    [Fact]
    public void Normalize_ClampsOutOfRangeAxesAndTriggers()
    {
        var normalized = PadState.Normalize(
            PadButtons.A,
            leftX: int.MinValue,
            leftY: int.MaxValue,
            rightX: -40000,
            rightY: 40000,
            leftTrigger: -5,
            rightTrigger: 300);

        Assert.Equal(PadButtons.A, normalized.Buttons);
        Assert.Equal(short.MinValue, normalized.LeftX);
        Assert.Equal(short.MaxValue, normalized.LeftY);
        Assert.Equal(short.MinValue, normalized.RightX);
        Assert.Equal(short.MaxValue, normalized.RightY);
        Assert.Equal(byte.MinValue, normalized.LeftTrigger);
        Assert.Equal(byte.MaxValue, normalized.RightTrigger);
    }

    [Fact]
    public void Normalize_PreservesValidExtremes()
    {
        var state = new PadState(
            PadButtons.Guide,
            short.MinValue,
            short.MaxValue,
            short.MaxValue,
            short.MinValue,
            byte.MinValue,
            byte.MaxValue);

        Assert.Equal(state, state.Normalize());
    }

    [Fact]
    public void Normalize_MasksUndefinedButtonBitsAndPreservesAllDefinedFlags()
    {
        const PadButtons allDefined =
            PadButtons.A | PadButtons.B | PadButtons.X | PadButtons.Y |
            PadButtons.LB | PadButtons.RB | PadButtons.Back | PadButtons.Start |
            PadButtons.LStick | PadButtons.RStick |
            PadButtons.DUp | PadButtons.DDown | PadButtons.DLeft | PadButtons.DRight |
            PadButtons.Guide;

        var withInvalidBit = allDefined | (PadButtons)(1 << 15);
        var normalized = new PadState(withInvalidBit, 0, 0, 0, 0, 0, 0).Normalize();

        Assert.Equal(allDefined, normalized.Buttons);
        Assert.True(normalized.Buttons.HasFlag(PadButtons.A | PadButtons.Guide | PadButtons.DUp));
    }

    [Fact]
    public void FakePad_RecordsSubmissionsAndRaisesRumble()
    {
        using var pad = new FakePad();
        Assert.False(pad.IsPlugged);
        Assert.Equal(PadResult.Fail(PadError.NotPlugged), pad.Submit(PadState.Neutral));

        Assert.Equal(PadResult.Ok(), pad.Plug());
        Assert.True(pad.IsPlugged);

        var submitted = new PadState(PadButtons.A | PadButtons.RB, 100, -200, 300, -400, 128, 255);
        Assert.Equal(PadResult.Ok(), pad.Submit(in submitted));
        Assert.Single(pad.Submissions);
        Assert.Equal(submitted, pad.Submissions[0]);

        (byte large, byte small)? received = null;
        pad.Rumble += (l, s) => received = (l, s);
        pad.RaiseRumble(200, 50);
        Assert.Equal(((byte)200, (byte)50), received);
    }
}
