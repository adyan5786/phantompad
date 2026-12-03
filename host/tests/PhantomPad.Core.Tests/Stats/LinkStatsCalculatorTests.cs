using PhantomPad.Core.Stats;
using PhantomPad.Core.Tests.Time;
using Xunit;

namespace PhantomPad.Core.Tests.Stats;

public sealed class LinkStatsCalculatorTests
{
    [Fact]
    public void RttSmoother_FirstSampleInitializes_SubsequentSamplesSmoothWithEwma()
    {
        var rtt = new RttSmoother(alpha: 0.125);
        Assert.False(rtt.HasSample);

        Assert.Equal(10.0, rtt.Update(10.0), 6);
        Assert.True(rtt.HasSample);
        Assert.Equal(10.0, rtt.LatestMs, 6);

        // 10 + (18 - 10) * 0.125 = 11.0
        Assert.Equal(11.0, rtt.Update(18.0), 6);
        Assert.Equal(18.0, rtt.LatestMs, 6);

        // Negative or NaN ignored
        Assert.Equal(11.0, rtt.Update(-5.0), 6);
        Assert.Equal(11.0, rtt.Update(double.NaN), 6);
        Assert.Equal(18.0, rtt.LatestMs, 6);

        rtt.Reset();
        Assert.False(rtt.HasSample);
        Assert.Equal(0.0, rtt.SmoothedMs, 6);
    }

    [Fact]
    public void JitterCalculator_FollowsRfc3550Smoothing()
    {
        var jitter = new JitterCalculator(gain: 1.0 / 16.0);
        Assert.False(jitter.HasSample);

        Assert.Equal(0.0, jitter.Update(10.0), 6);
        Assert.True(jitter.HasSample);

        // |26 - 10| = 16; 0 + (16 - 0) / 16 = 1.0
        Assert.Equal(1.0, jitter.Update(26.0), 6);

        // |26 - 26| = 0; 1 + (0 - 1) / 16 = 0.9375
        Assert.Equal(0.9375, jitter.Update(26.0), 6);

        jitter.Reset();
        Assert.False(jitter.HasSample);
        Assert.Equal(0.0, jitter.JitterMs, 6);
    }

    [Fact]
    public void LossWindowCalculator_SlidingWindowEvictsOldSamplesAndHandlesSessionReset()
    {
        var loss = new LossWindowCalculator(windowSize: 3);
        Assert.Equal(0.0, loss.LossPct, 6);

        // Sample 1: rx=9, lost=1 => 10%
        Assert.Equal(10.0, loss.UpdateCumulative(9, 1), 6);
        // Sample 2: rx=19, lost=1 (delta +10, +0) => 1/20 = 5%
        Assert.Equal(5.0, loss.UpdateCumulative(19, 1), 6);
        // Sample 3: rx=29, lost=1 (delta +10, +0) => 1/30 = 3.333...%
        Assert.Equal(100.0 / 30.0, loss.UpdateCumulative(29, 1), 6);

        // Sample 4 evicts Sample 1 (9, 1); remaining deltas: (10,0), (10,0), (10,0) => 0%
        Assert.Equal(0.0, loss.UpdateCumulative(39, 1), 6);
        Assert.Equal(30ul, loss.WindowReceived);
        Assert.Equal(0ul, loss.WindowLost);

        // Session reset (cumulative drops) resets window cleanly
        Assert.Equal(25.0, loss.UpdateCumulative(3, 1), 6);
        Assert.Equal(3ul, loss.WindowReceived);
        Assert.Equal(1ul, loss.WindowLost);
    }

    [Fact]
    public void LinkStatsCalculator_RecordsAckMetricsAndIgnoresNegativeRtt()
    {
        var calc = new LinkStatsCalculator(lossWindowSize: 10);

        LinkStatsSnapshot s1 = calc.RecordAck(
            rttUs: 4000,
            rxReceived: 10,
            rxLost: 0,
            rxOutOfOrder: 1,
            hostLoadPct: 24,
            hostQueueDepth: 2,
            ackCounter: 100);

        Assert.Equal(4.0, s1.LatestRttMs, 6);
        Assert.Equal(4.0, s1.SmoothedRttMs, 6);
        Assert.Equal(0.0, s1.JitterMs, 6);
        Assert.Equal(0.0, s1.LossPct, 6);
        Assert.Equal(1u, s1.RxOutOfOrder);
        Assert.Equal((byte)24, s1.HostLoadPct);
        Assert.Equal((byte)2, s1.HostQueueDepth);
        Assert.Equal(100ul, s1.AckCounter);
        Assert.Equal(1, s1.SampleCount);

        LinkStatsSnapshot s2 = calc.RecordAck(
            rttUs: -1,
            rxReceived: 19,
            rxLost: 1,
            rxOutOfOrder: 1,
            hostLoadPct: 30,
            hostQueueDepth: 0,
            ackCounter: 110);

        // RTT/jitter unchanged on negative rttUs, loss & load updated
        Assert.Equal(4.0, s2.SmoothedRttMs, 6);
        Assert.Equal(5.0, s2.LossPct, 6);
        Assert.Equal((byte)30, s2.HostLoadPct);
        Assert.Equal(2, s2.SampleCount);
    }

    [Fact]
    public void HostLoadCalculator_And_ProcessMonitor_ComputeBoundedPercentage()
    {
        Assert.Equal(HostLoadCalculator.UnknownLoadPct, HostLoadCalculator.ComputeLoadPct(0, 100, 4));
        Assert.Equal(HostLoadCalculator.UnknownLoadPct, HostLoadCalculator.ComputeLoadPct(100, -1, 4));
        Assert.Equal((byte)25, HostLoadCalculator.ComputeLoadPct(1000, 1000, 4));
        Assert.Equal((byte)100, HostLoadCalculator.ComputeLoadPct(1000, 9000, 4));

        var clock = new FakeClock();
        TimeSpan cpuTime = TimeSpan.FromMilliseconds(100);
        var monitor = new ProcessHostLoadMonitor(
            clock,
            minSampleInterval: TimeSpan.FromMilliseconds(500),
            readTotalCpuTime: () => cpuTime,
            processorCount: 4);

        // First call establishes baseline
        Assert.Equal(HostLoadCalculator.UnknownLoadPct, monitor.SampleLoadPct());

        // Before min interval returns cached unknown
        clock.Advance(TimeSpan.FromMilliseconds(200));
        cpuTime += TimeSpan.FromMilliseconds(200);
        Assert.Equal(HostLoadCalculator.UnknownLoadPct, monitor.SampleLoadPct());

        // After >= 500 ms total wall delta (1000ms wall, 1000ms CPU across 4 cores = 25%)
        clock.Advance(TimeSpan.FromMilliseconds(800));
        cpuTime += TimeSpan.FromMilliseconds(800);
        Assert.Equal((byte)25, monitor.SampleLoadPct());
    }
}
