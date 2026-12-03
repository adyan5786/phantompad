using PhantomPad.Core.Pad;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Pad;

public sealed class PadLifecycleTests
{
    [Theory]
    [InlineData(SessionEndReason.User, 0)]
    [InlineData(SessionEndReason.Error, 0)]
    [InlineData(SessionEndReason.Suspend, 15)]
    [InlineData(SessionEndReason.Idle, 15)]
    [InlineData(SessionEndReason.LinkLost, 20)]
    public void OnSessionEnded_NeutralizesImmediately_AndUnplugsAfterDefaultGrace(
        SessionEndReason reason,
        int expectedGraceSeconds)
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        var pressed = new PadState(PadButtons.A, 1000, -2000, 0, 0, 120, 0);
        Assert.Equal(PadResult.Ok(), lifecycle.OnInput(in pressed));

        lifecycle.OnSessionEnded(reason);

        Assert.Equal(2, pad.Submissions.Count);
        Assert.Equal(PadState.Neutral, pad.Submissions[^1]);
        Assert.Contains("Neutralized", events);

        if (expectedGraceSeconds == 0)
        {
            Assert.False(pad.IsPlugged);
            Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged" }, events);
        }
        else
        {
            Assert.True(pad.IsPlugged);
            Assert.True(lifecycle.HasPendingUnplug);
            Assert.Equal(new[] { "Plugged", "Neutralized" }, events);

            var justBefore = TimeSpan.FromSeconds(expectedGraceSeconds) - TimeSpan.FromMilliseconds(1);
            clock.Advance(justBefore);
            Assert.True(pad.IsPlugged);
            Assert.Equal(new[] { "Plugged", "Neutralized" }, events);

            clock.Advance(TimeSpan.FromMilliseconds(1));
            Assert.False(pad.IsPlugged);
            Assert.False(lifecycle.HasPendingUnplug);
            Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged" }, events);
        }
    }

    [Theory]
    [InlineData(SessionEndReason.User, 2)]
    [InlineData(SessionEndReason.Error, 3)]
    [InlineData(SessionEndReason.Suspend, 5)]
    [InlineData(SessionEndReason.Idle, 7)]
    [InlineData(SessionEndReason.LinkLost, 11)]
    public void OnSessionEnded_UsesConfiguredGracePerReason(SessionEndReason reason, int configuredSeconds)
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        var options = new PadLifecycleOptions
        {
            UserGrace = TimeSpan.FromSeconds(2),
            ErrorGrace = TimeSpan.FromSeconds(3),
            SuspendGrace = TimeSpan.FromSeconds(5),
            IdleGrace = TimeSpan.FromSeconds(7),
            LinkLostGrace = TimeSpan.FromSeconds(11),
        };
        using var lifecycle = new PadLifecycle(pad, clock, options);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        lifecycle.OnSessionEnded(reason);

        Assert.True(pad.IsPlugged);
        clock.Advance(TimeSpan.FromSeconds(configuredSeconds) - TimeSpan.FromMilliseconds(1));
        Assert.True(pad.IsPlugged);

        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.False(pad.IsPlugged);
    }

    [Theory]
    [InlineData("phone-1")]
    [InlineData("phone-2")]
    public void OnSessionStarted_WithinGrace_ReusesPluggedPadAndCancelsPendingUnplug(string nextDeviceId)
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        lifecycle.OnSessionEnded(SessionEndReason.Idle);
        Assert.True(lifecycle.HasPendingUnplug);

        clock.Advance(TimeSpan.FromSeconds(14));
        Assert.True(pad.IsPlugged);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted(nextDeviceId));
        Assert.False(lifecycle.HasPendingUnplug);
        Assert.Equal(nextDeviceId, lifecycle.ActiveDeviceId);
        Assert.Equal(0, clock.PendingCount);

        clock.Advance(TimeSpan.FromSeconds(30));
        Assert.True(pad.IsPlugged);
        Assert.Equal(new[] { "Plugged", "Neutralized" }, events);

        var nextInput = new PadState(PadButtons.B, 0, 0, 0, 0, 0, 200);
        Assert.Equal(PadResult.Ok(), lifecycle.OnInput(in nextInput));
        Assert.Equal(nextInput, pad.Submissions[^1]);
    }

    [Fact]
    public void OnSessionStarted_AfterGrace_PlugsNewPad()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        lifecycle.OnSessionEnded(SessionEndReason.LinkLost);

        clock.Advance(TimeSpan.FromSeconds(20));
        Assert.False(pad.IsPlugged);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-2"));
        Assert.True(pad.IsPlugged);
        Assert.Equal("phone-2", lifecycle.ActiveDeviceId);
        Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged", "Plugged" }, events);
    }

    [Fact]
    public void OnNeutralize_SubmitsNeutralImmediatelyAndRaisesNeutralized()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        Assert.Equal(PadResult.Fail(PadError.NotPlugged), lifecycle.OnNeutralize());
        Assert.Empty(events);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        var input = new PadState(PadButtons.X, 500, 500, 0, 0, 10, 20);
        Assert.Equal(PadResult.Ok(), lifecycle.OnInput(in input));

        Assert.Equal(PadResult.Ok(), lifecycle.OnNeutralize());
        Assert.Equal(PadState.Neutral, pad.Submissions[^1]);
        Assert.True(pad.IsPlugged);
        Assert.Equal(new[] { "Plugged", "Neutralized" }, events);
    }

    [Fact]
    public void Dispose_WhenActiveOrInGrace_NeutralizesAndUnplugs_AndIsIdempotent()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        lifecycle.OnSessionStarted("phone-1");
        lifecycle.OnInput(new PadState(PadButtons.Y, 100, 100, 0, 0, 0, 0));

        lifecycle.Dispose();
        Assert.False(pad.IsPlugged);
        Assert.Equal(PadState.Neutral, pad.Submissions[^1]);
        Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged" }, events);

        lifecycle.Dispose();
        Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged" }, events);
        Assert.Throws<ObjectDisposedException>(() => lifecycle.OnSessionStarted("phone-1"));
    }

    [Fact]
    public void Dispose_WhileInGrace_CancelsPendingTimerAndUnplugsOnce()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        lifecycle.OnSessionStarted("phone-1");
        lifecycle.OnSessionEnded(SessionEndReason.Suspend);
        Assert.Equal(1, clock.PendingCount);

        lifecycle.Dispose();
        Assert.False(pad.IsPlugged);
        Assert.Equal(0, clock.PendingCount);

        clock.Advance(TimeSpan.FromSeconds(30));
        Assert.Equal(new[] { "Plugged", "Neutralized", "Neutralized", "Unplugged" }, events);
    }

    [Fact]
    public void Dispose_WhenUnplugged_DoesNotRaiseEvents()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        lifecycle.Dispose();
        lifecycle.Dispose();

        Assert.Empty(events);
        Assert.Empty(pad.Submissions);
    }

    [Fact]
    public void RepeatedCalls_AreIdempotent()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        lifecycle.OnSessionEnded(SessionEndReason.User);
        Assert.Empty(events);

        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        Assert.Equal(PadResult.Ok(), lifecycle.OnSessionStarted("phone-1"));
        Assert.Equal(new[] { "Plugged" }, events);

        lifecycle.OnSessionEnded(SessionEndReason.Idle);
        clock.Advance(TimeSpan.FromSeconds(5));
        lifecycle.OnSessionEnded(SessionEndReason.Idle);

        Assert.Equal(new[] { "Plugged", "Neutralized" }, events);
        Assert.True(pad.IsPlugged);

        clock.Advance(TimeSpan.FromSeconds(10));
        Assert.False(pad.IsPlugged);
        Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged" }, events);

        lifecycle.OnSessionEnded(SessionEndReason.Idle);
        Assert.Equal(new[] { "Plugged", "Neutralized", "Unplugged" }, events);
    }

    [Fact]
    public void OnSessionStarted_WhenPlugFails_ReturnsFailureWithoutRaisingPlugged()
    {
        using var pad = new FakePad { PlugError = PadError.DriverMissing };
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var events = TrackEvents(lifecycle);

        var result = lifecycle.OnSessionStarted("phone-1");

        Assert.Equal(PadResult.Fail(PadError.DriverMissing), result);
        Assert.False(pad.IsPlugged);
        Assert.Null(lifecycle.ActiveDeviceId);
        Assert.Empty(events);
    }

    private static List<string> TrackEvents(PadLifecycle lifecycle)
    {
        var events = new List<string>();
        lifecycle.Plugged += () => events.Add("Plugged");
        lifecycle.Neutralized += () => events.Add("Neutralized");
        lifecycle.Unplugged += () => events.Add("Unplugged");
        return events;
    }
}
