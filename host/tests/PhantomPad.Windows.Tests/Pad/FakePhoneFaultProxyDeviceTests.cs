#if DEV_INSECURE_LINK
using System.Diagnostics;
using System.Net;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Session;
using PhantomPad.Core.Time;
using PhantomPad.Core.Transport;
using PhantomPad.Tools.FakePhone;
using PhantomPad.Tools.FaultProxy;
using PhantomPad.Windows.Pad;
using Xunit;

namespace PhantomPad.Windows.Tests.Pad;

[Trait("Category", "Device")]
public sealed class FakePhoneFaultProxyDeviceTests
{
    [DeviceFact]
    public async Task FakePhone_ThroughFaultProxy_MatchesFinalState_AndNeutralizesAfterWatchdog()
    {
        bool[] initiallyConnected = new bool[XInputNative.MaxUsers];
        for (uint i = 0; i < XInputNative.MaxUsers; i++)
            initiallyConnected[i] = XInputNative.XInputGetState(i, out _) == XInputNative.ErrorSuccess;

        using var pad = new ViGemPad();
        using var hostTransport = new UdpTransport(new IPEndPoint(IPAddress.Loopback, 0));
        using var host = new DevLinkHost(hostTransport, pad, SystemClock.Instance);
        using var proxy = new UdpFaultProxy(new FaultProxyOptions
        {
            ListenEndPoint = new IPEndPoint(IPAddress.Loopback, 0),
            TargetEndPoint = (IPEndPoint)hostTransport.LocalEndPoint,
            Seed = 42,
            LossPercent = 5.0,
            BaseDelayMs = 0,
            JitterMs = 20,
        });
        using var phone = new FakePhoneRunner();
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(10));

        Task hostTask = hostTransport.RunAsync(host.OnDatagramReceived, cts.Token);
        Task proxyTask = proxy.RunAsync(cts.Token);

        await phone.RunScriptAsync(
            proxy.ListenEndPoint,
            [
                (FakePhoneScenario.Mash, 125, 500),
                (FakePhoneScenario.HoldA, 125, 600),
            ],
            sendByeOnStop: false,
            cts.Token);

        Assert.True(host.IsPlugged, "Expected host pad to be plugged after STATE stream.");
        Assert.Equal(PadState.Neutral with { Buttons = PadButtons.A }, phone.LastSentState);

        PadState expectedFinal = phone.LastSentState;
        uint? foundUser = null;
        XInputState lastXInput = default;

        bool matchedFinal = WaitUntil(() =>
        {
            for (uint i = 0; i < XInputNative.MaxUsers; i++)
            {
                if (XInputNative.XInputGetState(i, out var xstate) != XInputNative.ErrorSuccess)
                    continue;

                if (!initiallyConnected[i] || XInputNative.MatchesState(xstate.Gamepad, expectedFinal))
                {
                    lastXInput = xstate;
                    if (XInputNative.MatchesState(xstate.Gamepad, expectedFinal))
                    {
                        foundUser = i;
                        return true;
                    }
                }
            }
            return false;
        }, timeoutMs: 200);

        Assert.True(
            matchedFinal && foundUser.HasValue,
            $"Final state did not match via XInput before watchdog. Last Buttons=0x{lastXInput.Gamepad.Buttons:X4}.");

        uint userIndex = foundUser.Value;

        bool neutralized = WaitUntil(() =>
            host.SessionState == SessionState.LinkLost &&
            XInputNative.XInputGetState(userIndex, out lastXInput) == XInputNative.ErrorSuccess &&
            XInputNative.MatchesState(lastXInput.Gamepad, PadState.Neutral),
            timeoutMs: 1000);

        Assert.True(
            neutralized,
            $"Pad did not neutralize after watchdog. SessionState={host.SessionState}, " +
            $"Buttons=0x{lastXInput.Gamepad.Buttons:X4}, LX={lastXInput.Gamepad.ThumbLX}, LY={lastXInput.Gamepad.ThumbLY}");
        Assert.Equal(0, lastXInput.Gamepad.Buttons);
        Assert.True(host.IsPlugged, "Pad should remain plugged during link-loss grace after watchdog neutralization.");

        cts.Cancel();
        await Task.WhenAll(hostTask, proxyTask);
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
}
#endif
