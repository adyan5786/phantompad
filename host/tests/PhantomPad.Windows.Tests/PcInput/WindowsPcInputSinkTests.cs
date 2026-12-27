using PhantomPad.Core.Protocol;
using PhantomPad.Windows.PcInput;
using Xunit;

namespace PhantomPad.Windows.Tests.PcInput;

public sealed class WindowsPcInputSinkTests
{
    [Fact]
    public void ApplyKeyboard_TapDownUp_EmitsExpectedSendInputEvents_AndReleaseAllReleasesHeldKeys()
    {
        var recorded = new List<WindowsPcInputSink.Input>();
        var sink = new WindowsPcInputSink(inputs =>
        {
            foreach (var input in inputs)
                recorded.Add(input);
            return (uint)inputs.Length;
        });

        sink.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.A, KeyboardModifiers.None));
        sink.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Down, PcKeyCode.ArrowUp, KeyboardModifiers.None));
        Assert.Equal(2, recorded.Count);
        Assert.Equal((ushort)'A', recorded[0].Data.Keyboard.Vk);
        Assert.Equal(0u, recorded[0].Data.Keyboard.Flags);
        Assert.Equal(WindowsPcInputSink.KeyEventFExtendedKey, recorded[1].Data.Keyboard.Flags);

        recorded.Clear();
        sink.ReleaseAll();
        Assert.Equal(2, recorded.Count);
        Assert.All(recorded, i => Assert.True((i.Data.Keyboard.Flags & WindowsPcInputSink.KeyEventFKeyUp) != 0));

        // Second ReleaseAll is a no-op
        recorded.Clear();
        sink.ReleaseAll();
        Assert.Empty(recorded);
    }

    [Fact]
    public void ApplyMouse_DiffsButtonTransitions_AppliesMoveAndWheel_AndReleaseAllReleasesHeldButtons()
    {
        var recorded = new List<WindowsPcInputSink.Input>();
        var sink = new WindowsPcInputSink(inputs =>
        {
            foreach (var input in inputs)
                recorded.Add(input);
            return (uint)inputs.Length;
        });

        // Press Left + move + wheel
        sink.ApplyMouse(new MousePayload(10, -4, 120, 0, MouseButtons.Left));
        Assert.Equal(3, recorded.Count);
        Assert.Equal(WindowsPcInputSink.MouseEventFMove, recorded[0].Data.Mouse.Flags);
        Assert.Equal(10, recorded[0].Data.Mouse.Dx);
        Assert.Equal(-4, recorded[0].Data.Mouse.Dy);
        Assert.Equal(WindowsPcInputSink.MouseEventFWheel, recorded[1].Data.Mouse.Flags);
        Assert.Equal(120u, recorded[1].Data.Mouse.MouseData);
        Assert.Equal(WindowsPcInputSink.MouseEventFLeftDown, recorded[2].Data.Mouse.Flags);

        // Keep Left held, press Right (only RightDown should be emitted)
        recorded.Clear();
        sink.ApplyMouse(new MousePayload(0, 0, 0, 0, MouseButtons.Left | MouseButtons.Right));
        Assert.Single(recorded);
        Assert.Equal(WindowsPcInputSink.MouseEventFRightDown, recorded[0].Data.Mouse.Flags);

        // ReleaseAll emits both LeftUp and RightUp
        recorded.Clear();
        sink.ReleaseAll();
        Assert.Equal(2, recorded.Count);
        Assert.Contains(recorded, i => i.Data.Mouse.Flags == WindowsPcInputSink.MouseEventFLeftUp);
        Assert.Contains(recorded, i => i.Data.Mouse.Flags == WindowsPcInputSink.MouseEventFRightUp);
    }

    [Fact]
    public void ApplyKeyboard_BlocksDisallowedKeys()
    {
        int calls = 0;
        var sink = new WindowsPcInputSink(_ => { calls++; return 0; });

        sink.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Tap, (PcKeyCode)0xFFFF, KeyboardModifiers.None));
        sink.ApplyKeyboard(new KeyboardPayload(KeyboardAction.Tap, PcKeyCode.CapsLock, KeyboardModifiers.None));
        Assert.Equal(0, calls);
    }
}
