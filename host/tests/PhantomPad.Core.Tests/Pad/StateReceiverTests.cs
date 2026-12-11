using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Pad;

public sealed class StateReceiverTests
{
    private static FrameHeader MakeHeader(ulong counter, MessageType type = MessageType.State, FrameFlags flags = FrameFlags.AckReq) =>
        new(ProtocolConstants.Version1, type, flags, 0x12345678, counter);

    private static StatePayload MakeState(
        PadButtons buttons = PadButtons.None,
        PadButtons latch = PadButtons.None,
        short leftX = 0,
        short leftY = 0) =>
        StatePayload.FromPadState(new PadState(buttons, leftX, leftY, 0, 0, 0, 0), latch, 1000);

    [Fact]
    public void Receive_DropsCounterZeroEqualOrOlder_AndNonStateFrames()
    {
        var clock = new FakeClock();
        using var receiver = new StateReceiver(clock);
        var states = new List<PadState>();
        var acks = new List<ulong>();
        receiver.StateReady += s => states.Add(s);
        receiver.Acked += c => acks.Add(c);

        Assert.False(receiver.Receive(MakeHeader(0), MakeState(PadButtons.A)));
        Assert.False(receiver.Receive(MakeHeader(5, MessageType.Ping), MakeState(PadButtons.A)));
        Assert.True(receiver.Receive(MakeHeader(5), MakeState(PadButtons.A, leftX: 1000)));
        Assert.False(receiver.Receive(MakeHeader(5), MakeState(PadButtons.B, leftX: 2000)));
        Assert.False(receiver.Receive(MakeHeader(3), MakeState(PadButtons.X, leftX: 3000)));
        Assert.True(receiver.Receive(MakeHeader(6), MakeState(PadButtons.Y, leftX: 4000)));

        Assert.Equal(2, states.Count);
        Assert.Equal(PadButtons.A, states[0].Buttons);
        Assert.Equal(1000, states[0].LeftX);
        Assert.Equal(PadButtons.Y, states[1].Buttons);
        Assert.Equal(4000, states[1].LeftX);
        Assert.Equal(new ulong[] { 5, 6 }, acks);
        Assert.Equal(1u, receiver.RxOutOfOrder);
    }

    [Fact]
    public void Receive_TapSafetyLatch_HoldsLatchedUpButtonForTapHoldMs_AndExpiresCleanly()
    {
        var clock = new FakeClock();
        using var receiver = new StateReceiver(clock);
        var states = new List<PadState>();
        receiver.StateReady += s => states.Add(s);

        Assert.True(receiver.Receive(MakeHeader(1), MakeState(PadButtons.None, PadButtons.A)));
        Assert.Equal(PadButtons.A, receiver.CurrentState.Buttons);

        clock.Advance(TimeSpan.FromMilliseconds(10));
        Assert.True(receiver.Receive(MakeHeader(2), MakeState(PadButtons.None, PadButtons.B)));
        Assert.Equal(PadButtons.A | PadButtons.B, receiver.CurrentState.Buttons);

        clock.Advance(TimeSpan.FromMilliseconds(19));
        Assert.Equal(PadButtons.A | PadButtons.B, receiver.CurrentState.Buttons);

        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(PadButtons.B, receiver.CurrentState.Buttons);

        clock.Advance(TimeSpan.FromMilliseconds(9));
        Assert.Equal(PadButtons.B, receiver.CurrentState.Buttons);

        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(PadButtons.None, receiver.CurrentState.Buttons);
        Assert.Equal(1, clock.PendingCount);

        clock.Advance(TimeSpan.FromMilliseconds(220));
        Assert.Equal(0, clock.PendingCount);
    }

    [Fact]
    public void Receive_TapSafetyLatch_DoesNotExtendButtonAlreadyDownInButtons()
    {
        var clock = new FakeClock();
        using var receiver = new StateReceiver(clock);

        Assert.True(receiver.Receive(MakeHeader(1), MakeState(PadButtons.A, PadButtons.A)));
        Assert.Equal(PadButtons.A, receiver.CurrentState.Buttons);

        clock.Advance(TimeSpan.FromMilliseconds(8));
        Assert.True(receiver.Receive(MakeHeader(2), MakeState(PadButtons.None, PadButtons.None)));
        Assert.Equal(PadButtons.None, receiver.CurrentState.Buttons);
    }

    [Fact]
    public void Watchdog_EmitsNeutralizeOnce_AndDroppedFramesDoNotResetIt()
    {
        var clock = new FakeClock();
        using var receiver = new StateReceiver(clock);
        var neutralizeCount = 0;
        receiver.Neutralize += () => neutralizeCount++;

        Assert.True(receiver.Receive(MakeHeader(1), MakeState(PadButtons.A, PadButtons.B, leftX: 12345)));
        Assert.True(receiver.Receive(MakeHeader(2), MakeState(PadButtons.A, leftX: 12345)));

        clock.Advance(TimeSpan.FromMilliseconds(200));
        Assert.False(receiver.Receive(MakeHeader(1), MakeState(PadButtons.X)));
        Assert.Equal(0, neutralizeCount);

        clock.Advance(TimeSpan.FromMilliseconds(49));
        Assert.Equal(0, neutralizeCount);

        clock.Advance(TimeSpan.FromMilliseconds(1));
        Assert.Equal(1, neutralizeCount);
        Assert.Equal(PadState.Neutral, receiver.CurrentState);
        Assert.Equal(0, clock.PendingCount);

        clock.Advance(TimeSpan.FromSeconds(5));
        Assert.Equal(1, neutralizeCount);
    }

    [Fact]
    public void Receive_AllocatesZeroBytesOnHotPath()
    {
        var clock = new FakeClock();
        using var receiver = new StateReceiver(clock);

        PadState lastState = default;
        ulong lastAck = 0;
        receiver.StateReady += s => lastState = s;
        receiver.Acked += c => lastAck = c;
        receiver.Neutralize += () => { };

        StatePayload warmupPayload = MakeState(PadButtons.A, PadButtons.B, leftX: 1000);
        for (ulong counter = 1; counter <= 10_000; counter++)
        {
            FrameHeader warmupHeader = MakeHeader(counter);
            Assert.True(receiver.Receive(in warmupHeader, in warmupPayload));
        }

        StatePayload steadyPayload = MakeState(PadButtons.A, PadButtons.B, leftX: 2000, leftY: -3000);
        var allAccepted = true;
        long before = GC.GetAllocatedBytesForCurrentThread();

        for (ulong counter = 10_001; counter <= 11_000; counter++)
        {
            FrameHeader header = new(ProtocolConstants.Version1, MessageType.State, FrameFlags.AckReq, 0x12345678, counter);
            if (!receiver.Receive(in header, in steadyPayload))
            {
                allAccepted = false;
                break;
            }
        }

        long after = GC.GetAllocatedBytesForCurrentThread();

        Assert.True(allAccepted);
        Assert.Equal(0, after - before);
        Assert.Equal(11_000UL, lastAck);
        Assert.Equal(PadButtons.A | PadButtons.B, lastState.Buttons);
        Assert.Equal(2000, lastState.LeftX);
    }
}
