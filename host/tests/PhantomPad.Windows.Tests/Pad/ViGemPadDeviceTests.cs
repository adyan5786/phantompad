using System.Diagnostics;
using PhantomPad.Core.Pad;
using PhantomPad.Windows.Pad;
using Xunit;
using Xunit.Abstractions;

namespace PhantomPad.Windows.Tests.Pad;

[Trait("Category", "Device")]
public sealed class ViGemPadDeviceTests(ITestOutputHelper output)
{
    private static readonly PadButtons[] XInputMappedButtons =
    [
        PadButtons.A,
        PadButtons.B,
        PadButtons.X,
        PadButtons.Y,
        PadButtons.LB,
        PadButtons.RB,
        PadButtons.Back,
        PadButtons.Start,
        PadButtons.LStick,
        PadButtons.RStick,
        PadButtons.DUp,
        PadButtons.DDown,
        PadButtons.DLeft,
        PadButtons.DRight,
    ];

    [DeviceFact]
    public void EachButtonAlone_RoundTripsThroughXInput()
    {
        using var pad = new ViGemPad();
        uint userIndex = PlugAndIdentify(pad);

        foreach (var button in XInputMappedButtons)
        {
            var expected = PadState.Neutral with { Buttons = button };
            Assert.True(pad.Submit(expected).IsSuccess);
            AssertReadbackMatches(userIndex, expected, $"button {button}");
        }

        // XInputGetState masks out the Guide bit (0x0400); verify submitting it causes no spurious bits.
        var guideState = PadState.Neutral with { Buttons = PadButtons.Guide };
        Assert.True(pad.Submit(guideState).IsSuccess);
        AssertReadbackMatches(userIndex, guideState, "button Guide");
    }

    [DeviceFact]
    public void AllButtons_RoundTripsThroughXInput()
    {
        using var pad = new ViGemPad();
        uint userIndex = PlugAndIdentify(pad);

        var allButtons = PadButtons.Guide;
        foreach (var button in XInputMappedButtons)
            allButtons |= button;

        var expected = PadState.Neutral with { Buttons = allButtons };
        Assert.True(pad.Submit(expected).IsSuccess);
        AssertReadbackMatches(userIndex, expected, "all buttons");
    }

    [DeviceFact]
    public void StickExtremesAndCentre_RoundTripThroughXInput()
    {
        using var pad = new ViGemPad();
        uint userIndex = PlugAndIdentify(pad);

        PadState[] cases =
        [
            PadState.Neutral with { LeftX = short.MinValue, LeftY = short.MinValue, RightX = short.MinValue, RightY = short.MinValue },
            PadState.Neutral with { LeftX = short.MaxValue, LeftY = short.MaxValue, RightX = short.MaxValue, RightY = short.MaxValue },
            PadState.Neutral with { LeftX = short.MinValue, LeftY = short.MaxValue, RightX = short.MaxValue, RightY = short.MinValue },
            PadState.Neutral with { LeftX = short.MaxValue, LeftY = short.MinValue, RightX = short.MinValue, RightY = short.MaxValue },
            PadState.Neutral,
        ];

        foreach (var expected in cases)
        {
            Assert.True(pad.Submit(expected).IsSuccess);
            AssertReadbackMatches(userIndex, expected, $"sticks ({expected.LeftX},{expected.LeftY},{expected.RightX},{expected.RightY})");
        }
    }

    [DeviceFact]
    public void Triggers_ZeroMidMax_RoundTripThroughXInput()
    {
        using var pad = new ViGemPad();
        uint userIndex = PlugAndIdentify(pad);

        (byte Left, byte Right)[] cases =
        [
            (0, 0),
            (128, 128),
            (255, 255),
            (0, 255),
            (255, 0),
            (128, 0),
        ];

        foreach (var (left, right) in cases)
        {
            var expected = PadState.Neutral with { LeftTrigger = left, RightTrigger = right };
            Assert.True(pad.Submit(expected).IsSuccess);
            AssertReadbackMatches(userIndex, expected, $"triggers ({left},{right})");
        }
    }

    [DeviceFact]
    public void Unplug_IsDetectedByXInput()
    {
        using var pad = new ViGemPad();
        uint userIndex = PlugAndIdentify(pad);

        Assert.Equal(XInputNative.ErrorSuccess, XInputNative.XInputGetState(userIndex, out _));

        pad.Unplug();

        bool disconnected = WaitUntil(() =>
            XInputNative.XInputGetState(userIndex, out _) == XInputNative.ErrorDeviceNotConnected,
            timeoutMs: 3000);

        Assert.True(disconnected, $"Expected user index {userIndex} to report disconnected after Unplug().");
    }

    [DeviceFact]
    public void SubmitToReadbackLatency_500Samples_ReportsStats()
    {
        using var pad = new ViGemPad();
        uint userIndex = PlugAndIdentify(pad);

        const int sampleCount = 500;
        var latenciesMs = new double[sampleCount];

        for (int i = 0; i < sampleCount; i++)
        {
            short marker = (short)(i + 1);
            var state = PadState.Neutral with { LeftX = marker };

            long start = Stopwatch.GetTimestamp();
            Assert.True(pad.Submit(state).IsSuccess);

            bool matched = SpinWaitUntil(() =>
                XInputNative.XInputGetState(userIndex, out var xstate) == XInputNative.ErrorSuccess &&
                xstate.Gamepad.ThumbLX == marker,
                timeoutMs: 1000);

            long end = Stopwatch.GetTimestamp();
            Assert.True(matched, $"Sample {i} was not observed by XInput within timeout.");

            latenciesMs[i] = (end - start) * 1000.0 / Stopwatch.Frequency;
        }

        Array.Sort(latenciesMs);
        double min = latenciesMs[0];
        double median = (latenciesMs[(sampleCount / 2) - 1] + latenciesMs[sampleCount / 2]) / 2.0;
        double max = latenciesMs[^1];

        string summary = $"Submit-to-readback latency ({sampleCount} samples): min={min:F3} ms, median={median:F3} ms, max={max:F3} ms";
        output.WriteLine(summary);
        Console.WriteLine(summary);
    }

    private static uint PlugAndIdentify(ViGemPad pad)
    {
        var result = pad.Plug();
        Assert.True(result.IsSuccess, $"ViGemPad.Plug() failed: {result.Error}");

        var probe = PadState.Neutral with { LeftX = 12345, RightY = -23456 };
        uint? foundIndex = null;

        bool found = WaitUntil(() =>
        {
            Assert.True(pad.Submit(probe).IsSuccess);
            for (uint i = 0; i < XInputNative.MaxUsers; i++)
            {
                if (XInputNative.XInputGetState(i, out var xstate) == XInputNative.ErrorSuccess &&
                    XInputNative.MatchesState(xstate.Gamepad, probe))
                {
                    foundIndex = i;
                    return true;
                }
            }
            return false;
        }, timeoutMs: 5000);

        Assert.True(found && foundIndex.HasValue, "Could not locate newly plugged ViGemPad user index via XInputGetState.");

        Assert.True(pad.Submit(PadState.Neutral).IsSuccess);
        AssertReadbackMatches(foundIndex.Value, PadState.Neutral, "initial neutral reset");
        return foundIndex.Value;
    }

    private static void AssertReadbackMatches(uint userIndex, in PadState expected, string label)
    {
        XInputState last = default;
        PadState expectedCopy = expected;

        bool matched = WaitUntil(() =>
            XInputNative.XInputGetState(userIndex, out last) == XInputNative.ErrorSuccess &&
            XInputNative.MatchesState(last.Gamepad, expectedCopy),
            timeoutMs: 1000);

        Assert.True(
            matched,
            $"XInput mismatch for {label} on index {userIndex}. " +
            $"Actual: Buttons=0x{last.Gamepad.Buttons:X4}, LT={last.Gamepad.LeftTrigger}, RT={last.Gamepad.RightTrigger}, " +
            $"LX={last.Gamepad.ThumbLX}, LY={last.Gamepad.ThumbLY}, RX={last.Gamepad.ThumbRX}, RY={last.Gamepad.ThumbRY}");
    }

    private static bool WaitUntil(Func<bool> condition, int timeoutMs)
    {
        long deadline = Stopwatch.GetTimestamp() + (long)(timeoutMs * (Stopwatch.Frequency / 1000.0));
        while (Stopwatch.GetTimestamp() < deadline)
        {
            if (condition())
                return true;
            Thread.Sleep(5);
        }
        return condition();
    }

    private static bool SpinWaitUntil(Func<bool> condition, int timeoutMs)
    {
        long deadline = Stopwatch.GetTimestamp() + (long)(timeoutMs * (Stopwatch.Frequency / 1000.0));
        var spin = new SpinWait();
        while (Stopwatch.GetTimestamp() < deadline)
        {
            if (condition())
                return true;
            spin.SpinOnce();
        }
        return condition();
    }
}
