using System.Text.Json;
using System.Text.Json.Serialization;
using PhantomPad.Core.Pad;
using PhantomPad.Core.Protocol;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Protocol;

internal static class ScenarioRunner
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNameCaseInsensitive = true,
        ReadCommentHandling = JsonCommentHandling.Skip,
    };

    public static void RunFile(string filePath)
    {
        string json = File.ReadAllText(filePath);
        ScenarioSpec spec = JsonSerializer.Deserialize<ScenarioSpec>(json, JsonOptions)
            ?? throw new InvalidDataException($"Failed to deserialize scenario file: {filePath}");

        Run(spec);
    }

    public static void Run(ScenarioSpec spec)
    {
        var clock = new FakeClock();
        var receiverOptions = new StateReceiverOptions
        {
            TapHoldMs = spec.Options?.TapHoldMs ?? 30,
            WatchdogMs = spec.Options?.WatchdogMs ?? 250,
        };
        using var receiver = new StateReceiver(clock, receiverOptions);

        var appliedStates = new List<PadState>();
        var ackedCounters = new List<ulong>();
        var neutralizeCount = 0;

        receiver.StateReady += state => appliedStates.Add(state);
        receiver.Acked += counter => ackedCounters.Add(counter);
        receiver.Neutralize += () => neutralizeCount++;

        IReadOnlyList<ScheduledPacket<ScenarioFrame>> scheduled = BuildSchedule(spec);
        var events = BuildTimeline(scheduled, spec.Expect?.Probes);

        int currentMs = 0;
        foreach (TimelineEvent ev in events)
        {
            if (ev.TimeMs > currentMs)
            {
                clock.Advance(TimeSpan.FromMilliseconds(ev.TimeMs - currentMs));
                currentMs = ev.TimeMs;
            }

            if (ev.Delivery is { } packet)
            {
                ScenarioFrame f = packet.Payload;
                var header = new FrameHeader(
                    ProtocolConstants.Version1,
                    MessageType.State,
                    FrameFlags.AckReq,
                    0x12345678,
                    f.Counter);
                var payload = StatePayload.FromPadState(
                    new PadState(
                        ParseButtons(f.Buttons),
                        f.LeftX,
                        f.LeftY,
                        f.RightX,
                        f.RightY,
                        f.LeftTrigger,
                        f.RightTrigger),
                    ParseButtons(f.Latch),
                    (ulong)ev.TimeMs * 1000UL);

                receiver.Receive(in header, in payload);
            }
            else if (ev.Probe is { } probe)
            {
                AssertProbe(probe, receiver, neutralizeCount);
            }
        }

        if (spec.AdvanceEndMs > currentMs)
            clock.Advance(TimeSpan.FromMilliseconds(spec.AdvanceEndMs - currentMs));

        AssertExpectations(spec, receiver, appliedStates, ackedCounters, neutralizeCount);
    }

    private static IReadOnlyList<ScheduledPacket<ScenarioFrame>> BuildSchedule(ScenarioSpec spec)
    {
        var input = new List<(int SendTimeMs, ScenarioFrame Frame)>();
        if (spec.Frames is not null)
        {
            foreach (ScenarioFrame frame in spec.Frames)
            {
                if (!frame.Drop)
                    input.Add((frame.SendTimeMs, frame));
            }
        }

        if (spec.FrameSeries is { } series)
        {
            for (int i = 0; i < series.Count; i++)
            {
                int sendTimeMs = series.StartTimeMs + (i * series.IntervalMs);
                ulong counter = series.StartCounter + (ulong)i;
                var frame = new ScenarioFrame
                {
                    SendTimeMs = sendTimeMs,
                    Counter = counter,
                    Buttons = series.Buttons ?? "None",
                    Latch = series.Latch ?? "None",
                    LeftX = (short)(series.LeftXBase + (i * series.LeftXStep)),
                    LeftY = series.LeftY,
                    RightX = series.RightX,
                    RightY = series.RightY,
                    LeftTrigger = series.LeftTrigger,
                    RightTrigger = series.RightTrigger,
                };
                input.Add((sendTimeMs, frame));
            }
        }

        var faultSim = new FaultSim(spec.FaultSim ?? new FaultSimOptions());
        IReadOnlyList<ScheduledPacket<ScenarioFrame>> simulated = faultSim.Simulate(input);

        var result = new List<ScheduledPacket<ScenarioFrame>>(simulated.Count);
        foreach (ScheduledPacket<ScenarioFrame> pkt in simulated)
        {
            int deliveryMs = pkt.Payload.DeliveryTimeMsOverride ?? pkt.DeliveryTimeMs;
            if (spec.Stall is { } stall &&
                deliveryMs >= stall.StartMs &&
                deliveryMs < stall.StartMs + stall.DurationMs)
            {
                deliveryMs = stall.StartMs + stall.DurationMs;
            }

            result.Add(pkt with { DeliveryTimeMs = deliveryMs });
        }

        bool newestFirstInStall = spec.Stall?.NewestFirst ?? false;
        int stallEndMs = spec.Stall is { } st ? st.StartMs + st.DurationMs : -1;

        result.Sort((a, b) =>
        {
            int cmp = a.DeliveryTimeMs.CompareTo(b.DeliveryTimeMs);
            if (cmp != 0)
                return cmp;

            if (newestFirstInStall && a.DeliveryTimeMs == stallEndMs)
            {
                int counterCmp = b.Payload.Counter.CompareTo(a.Payload.Counter);
                if (counterCmp != 0)
                    return counterCmp;
            }

            int idxCmp = a.SendIndex.CompareTo(b.SendIndex);
            return idxCmp != 0 ? idxCmp : a.IsDuplicate.CompareTo(b.IsDuplicate);
        });

        return result;
    }

    private static List<TimelineEvent> BuildTimeline(
        IReadOnlyList<ScheduledPacket<ScenarioFrame>> scheduled,
        IReadOnlyList<ScenarioProbe>? probes)
    {
        var events = new List<TimelineEvent>(scheduled.Count + (probes?.Count ?? 0));
        for (int i = 0; i < scheduled.Count; i++)
            events.Add(new TimelineEvent(scheduled[i].DeliveryTimeMs, 0, i, scheduled[i], null));

        if (probes is not null)
        {
            for (int i = 0; i < probes.Count; i++)
                events.Add(new TimelineEvent(probes[i].AtMs, 1, i, null, probes[i]));
        }

        events.Sort(static (a, b) =>
        {
            int timeCmp = a.TimeMs.CompareTo(b.TimeMs);
            if (timeCmp != 0)
                return timeCmp;

            int kindCmp = a.Kind.CompareTo(b.Kind);
            return kindCmp != 0 ? kindCmp : a.Sequence.CompareTo(b.Sequence);
        });

        return events;
    }

    private static void AssertProbe(ScenarioProbe probe, StateReceiver receiver, int neutralizeCount)
    {
        if (probe.Buttons is not null)
            Assert.Equal(ParseButtons(probe.Buttons), receiver.CurrentState.Buttons);
        if (probe.LeftX is { } expectedLeftX)
            Assert.Equal(expectedLeftX, receiver.CurrentState.LeftX);
        if (probe.NeutralizeCount is { } expectedNeutralize)
            Assert.Equal(expectedNeutralize, neutralizeCount);
        if (probe.NewestCounter is { } expectedNewest)
            Assert.Equal(expectedNewest, receiver.NewestCounter);
    }

    private static void AssertExpectations(
        ScenarioSpec spec,
        StateReceiver receiver,
        IReadOnlyList<PadState> appliedStates,
        IReadOnlyList<ulong> ackedCounters,
        int neutralizeCount)
    {
        ScenarioExpect? expect = spec.Expect;
        if (expect is null)
            return;

        if (expect.MinAppliedCount is { } minApplied)
            Assert.True(appliedStates.Count >= minApplied, $"Expected >= {minApplied} applied states, got {appliedStates.Count}.");
        if (expect.MaxAppliedCount is { } maxApplied)
            Assert.True(appliedStates.Count <= maxApplied, $"Expected <= {maxApplied} applied states, got {appliedStates.Count}.");

        if (expect.StrictlyIncreasingAcks == true)
        {
            for (int i = 1; i < ackedCounters.Count; i++)
                Assert.True(ackedCounters[i] > ackedCounters[i - 1], $"Ack counter {ackedCounters[i]} is not > {ackedCounters[i - 1]}.");
        }

        if (expect.ExpectedAcks is not null)
            Assert.Equal(expect.ExpectedAcks, ackedCounters);
        if (expect.NeutralizeCount is { } expNeutralize)
            Assert.Equal(expNeutralize, neutralizeCount);
        if (expect.MinRxLost is { } minLost)
            Assert.True(receiver.RxLost >= minLost, $"Expected RxLost >= {minLost}, got {receiver.RxLost}.");
        if (expect.MinRxOutOfOrder is { } minOoo)
            Assert.True(receiver.RxOutOfOrder >= minOoo, $"Expected RxOutOfOrder >= {minOoo}, got {receiver.RxOutOfOrder}.");
        if (expect.FinalButtons is not null)
            Assert.Equal(ParseButtons(expect.FinalButtons), receiver.CurrentState.Buttons);
        if (expect.FinalLeftX is { } finalLeftX)
            Assert.Equal(finalLeftX, receiver.CurrentState.LeftX);
    }

    private static PadButtons ParseButtons(string? value)
    {
        if (string.IsNullOrWhiteSpace(value))
            return PadButtons.None;

        return Enum.Parse<PadButtons>(value, ignoreCase: true);
    }

    private readonly record struct TimelineEvent(
        int TimeMs,
        int Kind,
        int Sequence,
        ScheduledPacket<ScenarioFrame>? Delivery,
        ScenarioProbe? Probe);
}

internal sealed record ScenarioSpec
{
    public string Name { get; init; } = string.Empty;
    public string? Description { get; init; }
    public StateReceiverOptions? Options { get; init; }
    public FaultSimOptions? FaultSim { get; init; }
    public ScenarioStall? Stall { get; init; }
    public IReadOnlyList<ScenarioFrame>? Frames { get; init; }
    public ScenarioFrameSeries? FrameSeries { get; init; }
    public int AdvanceEndMs { get; init; }
    public ScenarioExpect? Expect { get; init; }
}

internal sealed record ScenarioStall
{
    public int StartMs { get; init; }
    public int DurationMs { get; init; }
    public bool NewestFirst { get; init; }
}

internal sealed record ScenarioFrame
{
    public int SendTimeMs { get; init; }
    public ulong Counter { get; init; }
    public string? Buttons { get; init; }
    public string? Latch { get; init; }
    public short LeftX { get; init; }
    public short LeftY { get; init; }
    public short RightX { get; init; }
    public short RightY { get; init; }
    public byte LeftTrigger { get; init; }
    public byte RightTrigger { get; init; }
    public bool Drop { get; init; }
    public int? DeliveryTimeMsOverride { get; init; }
}

internal sealed record ScenarioFrameSeries
{
    public int Count { get; init; }
    public int IntervalMs { get; init; }
    public int StartTimeMs { get; init; }
    public ulong StartCounter { get; init; } = 1;
    public string? Buttons { get; init; }
    public string? Latch { get; init; }
    public short LeftXBase { get; init; }
    public short LeftXStep { get; init; }
    public short LeftY { get; init; }
    public short RightX { get; init; }
    public short RightY { get; init; }
    public byte LeftTrigger { get; init; }
    public byte RightTrigger { get; init; }
}

internal sealed record ScenarioProbe
{
    public int AtMs { get; init; }
    public string? Buttons { get; init; }
    public short? LeftX { get; init; }
    public int? NeutralizeCount { get; init; }
    public ulong? NewestCounter { get; init; }
}

internal sealed record ScenarioExpect
{
    public int? MinAppliedCount { get; init; }
    public int? MaxAppliedCount { get; init; }
    public bool? StrictlyIncreasingAcks { get; init; }
    public ulong[]? ExpectedAcks { get; init; }
    public int? NeutralizeCount { get; init; }
    public uint? MinRxLost { get; init; }
    public uint? MinRxOutOfOrder { get; init; }
    public string? FinalButtons { get; init; }
    public short? FinalLeftX { get; init; }
    public IReadOnlyList<ScenarioProbe>? Probes { get; init; }
}
