using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Session;
using PhantomPad.Core.Tests.Pad;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Session;

public sealed class HostSessionTests
{
    private const string PrimaryDevice = "phone-1";
    private const string OtherDevice = "phone-2";
    private static readonly PadState SampleInput = new(PadButtons.A | PadButtons.Start, 1200, -3400, 0, 0, 180, 40);

    public static TheoryData<string, SessionState, SessionEvent, SessionState, SessionEndReason?, bool, PadOutput>
        TransitionMatrixCases()
    {
        var data = new TheoryData<string, SessionState, SessionEvent, SessionState, SessionEndReason?, bool, PadOutput>();

        void Add(
            string label,
            SessionState from,
            SessionEvent evt,
            SessionState to,
            SessionEndReason? endReason,
            bool accepted,
            PadOutput output) =>
            data.Add(label, from, evt, to, endReason, accepted, output);

        // Idle (all 8 events illegal)
        Add("Idle+HandshakeOk", SessionState.Idle, SessionEvent.HandshakeOk(PrimaryDevice), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+HandshakeFail", SessionState.Idle, SessionEvent.HandshakeFail(), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+FrameValid", SessionState.Idle, SessionEvent.FrameValid(in SampleInput), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+WatchdogTimeout", SessionState.Idle, SessionEvent.WatchdogTimeout(), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+ByeReceived", SessionState.Idle, SessionEvent.ByeReceived(ByeReason.Suspend), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+GraceExpired", SessionState.Idle, SessionEvent.GraceExpired(), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+UserDisconnect", SessionState.Idle, SessionEvent.UserDisconnect(), SessionState.Idle, null, false, PadOutput.None);
        Add("Idle+Resume", SessionState.Idle, SessionEvent.Resume(PrimaryDevice), SessionState.Idle, null, false, PadOutput.None);

        // Handshaking
        Add("Handshaking+HandshakeOk", SessionState.Handshaking, SessionEvent.HandshakeOk(PrimaryDevice), SessionState.Active, null, true, PadOutput.Start(PrimaryDevice));
        Add("Handshaking+HandshakeFail", SessionState.Handshaking, SessionEvent.HandshakeFail(), SessionState.Ended, SessionEndReason.Error, true, PadOutput.None);
        Add("Handshaking+FrameValid", SessionState.Handshaking, SessionEvent.FrameValid(in SampleInput), SessionState.Handshaking, null, false, PadOutput.None);
        Add("Handshaking+WatchdogTimeout", SessionState.Handshaking, SessionEvent.WatchdogTimeout(), SessionState.Handshaking, null, false, PadOutput.None);
        Add("Handshaking+ByeReceived", SessionState.Handshaking, SessionEvent.ByeReceived(ByeReason.Idle), SessionState.Handshaking, null, false, PadOutput.None);
        Add("Handshaking+GraceExpired", SessionState.Handshaking, SessionEvent.GraceExpired(), SessionState.Handshaking, null, false, PadOutput.None);
        Add("Handshaking+UserDisconnect", SessionState.Handshaking, SessionEvent.UserDisconnect(), SessionState.Ended, SessionEndReason.User, true, PadOutput.None);
        Add("Handshaking+Resume", SessionState.Handshaking, SessionEvent.Resume(PrimaryDevice), SessionState.Handshaking, null, false, PadOutput.None);

        // Active
        Add("Active+HandshakeOk", SessionState.Active, SessionEvent.HandshakeOk(PrimaryDevice), SessionState.Active, null, false, PadOutput.None);
        Add("Active+HandshakeFail", SessionState.Active, SessionEvent.HandshakeFail(), SessionState.Active, null, false, PadOutput.None);
        Add("Active+FrameValid", SessionState.Active, SessionEvent.FrameValid(in SampleInput), SessionState.Active, null, true, PadOutput.Input(in SampleInput));
        Add("Active+WatchdogTimeout", SessionState.Active, SessionEvent.WatchdogTimeout(), SessionState.LinkLost, null, true, PadOutput.Neutralize());
        Add("Active+ByeReceived", SessionState.Active, SessionEvent.ByeReceived(ByeReason.Suspend), SessionState.Ended, SessionEndReason.Suspend, true, PadOutput.End(SessionEndReason.Suspend));
        Add("Active+GraceExpired", SessionState.Active, SessionEvent.GraceExpired(), SessionState.Active, null, false, PadOutput.None);
        Add("Active+UserDisconnect", SessionState.Active, SessionEvent.UserDisconnect(), SessionState.Ended, SessionEndReason.User, true, PadOutput.End(SessionEndReason.User));
        Add("Active+Resume", SessionState.Active, SessionEvent.Resume(PrimaryDevice), SessionState.Active, null, false, PadOutput.None);

        // LinkLost (including same-device and different-device Resume)
        Add("LinkLost+HandshakeOk", SessionState.LinkLost, SessionEvent.HandshakeOk(PrimaryDevice), SessionState.LinkLost, null, false, PadOutput.None);
        Add("LinkLost+HandshakeFail", SessionState.LinkLost, SessionEvent.HandshakeFail(), SessionState.LinkLost, null, false, PadOutput.None);
        Add("LinkLost+FrameValid", SessionState.LinkLost, SessionEvent.FrameValid(in SampleInput), SessionState.LinkLost, null, false, PadOutput.None);
        Add("LinkLost+WatchdogTimeout", SessionState.LinkLost, SessionEvent.WatchdogTimeout(), SessionState.LinkLost, null, false, PadOutput.None);
        Add("LinkLost+ByeReceived", SessionState.LinkLost, SessionEvent.ByeReceived(ByeReason.Idle), SessionState.Ended, SessionEndReason.Idle, true, PadOutput.End(SessionEndReason.Idle));
        Add("LinkLost+GraceExpired", SessionState.LinkLost, SessionEvent.GraceExpired(), SessionState.Ended, SessionEndReason.LinkLost, true, PadOutput.End(SessionEndReason.LinkLost));
        Add("LinkLost+UserDisconnect", SessionState.LinkLost, SessionEvent.UserDisconnect(), SessionState.Ended, SessionEndReason.User, true, PadOutput.End(SessionEndReason.User));
        Add("LinkLost+Resume(same)", SessionState.LinkLost, SessionEvent.Resume(PrimaryDevice), SessionState.Active, null, true, PadOutput.Start(PrimaryDevice));
        Add("LinkLost+Resume(other)", SessionState.LinkLost, SessionEvent.Resume(OtherDevice), SessionState.LinkLost, null, false, PadOutput.None);

        // Ended (all 8 events illegal; preserves existing EndReason = User)
        Add("Ended+HandshakeOk", SessionState.Ended, SessionEvent.HandshakeOk(PrimaryDevice), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+HandshakeFail", SessionState.Ended, SessionEvent.HandshakeFail(), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+FrameValid", SessionState.Ended, SessionEvent.FrameValid(in SampleInput), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+WatchdogTimeout", SessionState.Ended, SessionEvent.WatchdogTimeout(), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+ByeReceived", SessionState.Ended, SessionEvent.ByeReceived(ByeReason.Error), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+GraceExpired", SessionState.Ended, SessionEvent.GraceExpired(), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+UserDisconnect", SessionState.Ended, SessionEvent.UserDisconnect(), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);
        Add("Ended+Resume", SessionState.Ended, SessionEvent.Resume(PrimaryDevice), SessionState.Ended, SessionEndReason.User, false, PadOutput.None);

        return data;
    }

    [Fact]
    public void TransitionMatrix_CoversEveryStateByEventPair()
    {
        var covered = new HashSet<(SessionState, SessionEventKind)>();
        foreach (var row in TransitionMatrixCases())
        {
            var from = (SessionState)row[1];
            var evt = (SessionEvent)row[2];
            covered.Add((from, evt.Kind));
        }

        foreach (var state in Enum.GetValues<SessionState>())
        {
            foreach (var kind in Enum.GetValues<SessionEventKind>())
            {
                Assert.True(
                    covered.Contains((state, kind)),
                    $"Missing state x event pair in TransitionMatrixCases: ({state}, {kind})");
            }
        }
    }

    [Theory]
    [MemberData(nameof(TransitionMatrixCases))]
    public void StateByEventMatrix_ProducesExpectedStateAndPadLifecycleOutput(
        string _,
        SessionState initialState,
        SessionEvent sessionEvent,
        SessionState expectedState,
        SessionEndReason? expectedEndReason,
        bool expectedAccepted,
        PadOutput expectedOutput)
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var lifecycleEvents = new List<string>();
        lifecycle.Plugged += () => lifecycleEvents.Add("Plugged");
        lifecycle.Neutralized += () => lifecycleEvents.Add("Neutralized");
        lifecycle.Unplugged += () => lifecycleEvents.Add("Unplugged");

        var session = CreateSessionInState(initialState, lifecycle);
        lifecycleEvents.Clear();
        int priorSubmissions = pad.Submissions.Count;

        SessionTransition transition = session.Apply(in sessionEvent);

        Assert.Equal(initialState, transition.PreviousState);
        Assert.Equal(expectedState, transition.NewState);
        Assert.Equal(expectedEndReason, transition.EndReason);
        Assert.Equal(expectedAccepted, transition.Accepted);
        Assert.Equal(expectedOutput, transition.Output);

        Assert.Equal(expectedState, session.State);
        Assert.Equal(expectedEndReason, session.EndReason);
        Assert.Equal(expectedAccepted ? 0 : 1, session.IllegalEventCount);

        AssertPadLifecycleEffect(expectedOutput, lifecycle, pad, lifecycleEvents, priorSubmissions);
    }

    [Fact]
    public void LinkLost_NeutralizesImmediately_KeepsPadForGrace_AndResumeReattaches()
    {
        using var pad = new FakePad();
        var clock = new FakeClock();
        using var lifecycle = new PadLifecycle(pad, clock);
        var session = CreateSessionInState(SessionState.Active, lifecycle);

        var pressed = new PadState(PadButtons.X, 4000, -1000, 0, 0, 99, 0);
        Assert.True(session.OnFrameValid(in pressed).Accepted);
        Assert.Equal(pressed, pad.Submissions[^1]);

        var lost = session.OnWatchdogTimeout();
        Assert.Equal(SessionState.LinkLost, lost.NewState);
        Assert.Equal(PadOutput.Neutralize(), lost.Output);
        Assert.Equal(PadState.Neutral, pad.Submissions[^1]);
        Assert.True(pad.IsPlugged);
        Assert.Equal(PrimaryDevice, lifecycle.ActiveDeviceId);

        clock.Advance(TimeSpan.FromSeconds(19));
        Assert.True(pad.IsPlugged);

        var resumed = session.OnResume(PrimaryDevice);
        Assert.True(resumed.Accepted);
        Assert.Equal(SessionState.Active, resumed.NewState);
        Assert.Equal(PadOutput.Start(PrimaryDevice), resumed.Output);
        Assert.True(pad.IsPlugged);

        var nextInput = new PadState(PadButtons.B, 0, 0, 500, 500, 0, 200);
        Assert.True(session.OnFrameValid(in nextInput).Accepted);
        Assert.Equal(nextInput, pad.Submissions[^1]);
    }

    [Fact]
    public void BeginHandshake_OnlyAllowedFromIdle_AndIllegalEventsAreCounted()
    {
        var session = new HostSession();

        Assert.True(session.BeginHandshake().Accepted);
        Assert.Equal(SessionState.Handshaking, session.State);
        Assert.Equal(0, session.IllegalEventCount);

        Assert.False(session.BeginHandshake().Accepted);
        Assert.False(session.OnFrameValid(in SampleInput).Accepted);
        Assert.Equal(SessionState.Handshaking, session.State);
        Assert.Equal(2, session.IllegalEventCount);

        Assert.True(session.OnHandshakeOk(PrimaryDevice).Accepted);
        Assert.False(session.BeginHandshake().Accepted);
        Assert.Equal(SessionState.Active, session.State);
        Assert.Equal(3, session.IllegalEventCount);

        Assert.True(session.OnWatchdogTimeout().Accepted);
        Assert.False(session.BeginHandshake().Accepted);
        Assert.Equal(SessionState.LinkLost, session.State);
        Assert.Equal(4, session.IllegalEventCount);

        Assert.True(session.OnGraceExpired().Accepted);
        Assert.False(session.BeginHandshake().Accepted);
        Assert.Equal(SessionState.Ended, session.State);
        Assert.Equal(SessionEndReason.LinkLost, session.EndReason);
        Assert.Equal(5, session.IllegalEventCount);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("   ")]
    public void DeviceIdEvents_RejectNullOrWhitespace(string? badDeviceId)
    {
        var session = new HostSession();
        Assert.ThrowsAny<ArgumentException>(() => session.OnHandshakeOk(badDeviceId!));
        Assert.ThrowsAny<ArgumentException>(() => session.OnResume(badDeviceId!));
    }

    private static HostSession CreateSessionInState(SessionState state, PadLifecycle lifecycle)
    {
        var session = new HostSession(lifecycle);
        if (state == SessionState.Idle)
            return session;

        Assert.True(session.BeginHandshake().Accepted);
        if (state == SessionState.Handshaking)
            return session;

        Assert.True(session.OnHandshakeOk(PrimaryDevice).Accepted);
        if (state == SessionState.Active)
            return session;

        if (state == SessionState.LinkLost)
        {
            Assert.True(session.OnWatchdogTimeout().Accepted);
            return session;
        }

        if (state == SessionState.Ended)
        {
            Assert.True(session.OnUserDisconnect().Accepted);
            return session;
        }

        throw new ArgumentOutOfRangeException(nameof(state), state, "Unsupported initial state.");
    }

    private static void AssertPadLifecycleEffect(
        PadOutput expectedOutput,
        PadLifecycle lifecycle,
        FakePad pad,
        List<string> lifecycleEvents,
        int priorSubmissions)
    {
        switch (expectedOutput.Kind)
        {
            case PadOutputKind.None:
                Assert.Empty(lifecycleEvents);
                Assert.Equal(priorSubmissions, pad.Submissions.Count);
                break;

            case PadOutputKind.Start:
                Assert.True(pad.IsPlugged);
                Assert.Equal(expectedOutput.DeviceId, lifecycle.ActiveDeviceId);
                Assert.Equal(priorSubmissions, pad.Submissions.Count);
                break;

            case PadOutputKind.Input:
                Assert.Empty(lifecycleEvents);
                Assert.Equal(priorSubmissions + 1, pad.Submissions.Count);
                Assert.Equal(expectedOutput.PadState, pad.Submissions[^1]);
                break;

            case PadOutputKind.Neutralize:
                Assert.Equal(new[] { "Neutralized" }, lifecycleEvents);
                Assert.Equal(priorSubmissions + 1, pad.Submissions.Count);
                Assert.Equal(PadState.Neutral, pad.Submissions[^1]);
                Assert.True(pad.IsPlugged);
                break;

            case PadOutputKind.End:
                Assert.Contains("Neutralized", lifecycleEvents);
                Assert.Equal(priorSubmissions + 1, pad.Submissions.Count);
                Assert.Equal(PadState.Neutral, pad.Submissions[^1]);
                Assert.Null(lifecycle.ActiveDeviceId);
                if (expectedOutput.EndReason is SessionEndReason.User or SessionEndReason.Error)
                    Assert.False(pad.IsPlugged);
                else
                    Assert.True(lifecycle.HasPendingUnplug);
                break;
        }
    }
}
