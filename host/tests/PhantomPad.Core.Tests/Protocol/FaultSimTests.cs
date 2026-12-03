using PhantomPad.Core.Protocol;
using Xunit;

namespace PhantomPad.Core.Tests.Protocol;

public sealed class FaultSimTests
{
    [Fact]
    public void Simulate_IsDeterministicForSameSeed()
    {
        var input = Enumerable.Range(0, 40).Select(i => (i * 10, i + 1)).ToList();
        var options = new FaultSimOptions
        {
            Seed = 2026,
            LossRate = 0.25,
            DuplicateRate = 0.30,
            ReorderRate = 0.40,
            BaseDelayMs = 5,
            JitterMs = 8,
            ReorderMaxDelayMs = 45,
            DuplicateMaxDelayMs = 20,
        };

        IReadOnlyList<ScheduledPacket<int>> run1 = new FaultSim(options).Simulate(input);
        IReadOnlyList<ScheduledPacket<int>> run2 = new FaultSim(options).Simulate(input);

        Assert.Equal(run1, run2);
        Assert.Contains(run1, static p => p.IsDuplicate);
    }

    [Fact]
    public void Simulate_AppliesLossDuplicateReorderAndDelay()
    {
        var input = Enumerable.Range(0, 100).Select(i => (i * 10, i + 1)).ToList();

        IReadOnlyList<ScheduledPacket<int>> lost = new FaultSim(new FaultSimOptions { Seed = 7, LossRate = 0.2 }).Simulate(input);
        Assert.InRange(lost.Count, 65, 95);

        IReadOnlyList<ScheduledPacket<int>> dups = new FaultSim(new FaultSimOptions { Seed = 7, DuplicateRate = 1.0, DuplicateMaxDelayMs = 5 }).Simulate(input);
        Assert.Equal(200, dups.Count);

        IReadOnlyList<ScheduledPacket<int>> reordered = new FaultSim(new FaultSimOptions { Seed = 7, ReorderRate = 0.5, ReorderMaxDelayMs = 50 }).Simulate(input);
        var hasOutOfOrder = false;
        for (int i = 1; i < reordered.Count; i++)
        {
            if (reordered[i].Payload < reordered[i - 1].Payload)
            {
                hasOutOfOrder = true;
                break;
            }
        }
        Assert.True(hasOutOfOrder);

        IReadOnlyList<ScheduledPacket<int>> delayed = new FaultSim(new FaultSimOptions { Seed = 7, BaseDelayMs = 15, JitterMs = 5 }).Simulate(input);
        Assert.All(delayed, p => Assert.InRange(p.DeliveryTimeMs, (p.Payload - 1) * 10 + 15, (p.Payload - 1) * 10 + 20));
    }
}
