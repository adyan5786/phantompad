namespace PhantomPad.Core.Protocol;

public sealed record FaultSimOptions
{
    public int Seed { get; init; } = 1;

    public double LossRate { get; init; }

    public double DuplicateRate { get; init; }

    public double ReorderRate { get; init; }

    public int BaseDelayMs { get; init; }

    public int JitterMs { get; init; }

    public int ReorderMaxDelayMs { get; init; } = 40;

    public int DuplicateMaxDelayMs { get; init; } = 15;
}

public readonly record struct ScheduledPacket<T>(
    int DeliveryTimeMs,
    int SendIndex,
    bool IsDuplicate,
    T Payload);

public sealed class FaultSim
{
    private readonly FaultSimOptions _options;
    private ulong _rngState;

    public FaultSim(FaultSimOptions? options = null)
    {
        options ??= new FaultSimOptions();
        ValidateRate(options.LossRate, nameof(options.LossRate));
        ValidateRate(options.DuplicateRate, nameof(options.DuplicateRate));
        ValidateRate(options.ReorderRate, nameof(options.ReorderRate));
        if (options.BaseDelayMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.BaseDelayMs, "BaseDelayMs cannot be negative.");
        if (options.JitterMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.JitterMs, "JitterMs cannot be negative.");
        if (options.ReorderMaxDelayMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.ReorderMaxDelayMs, "ReorderMaxDelayMs cannot be negative.");
        if (options.DuplicateMaxDelayMs < 0)
            throw new ArgumentOutOfRangeException(nameof(options), options.DuplicateMaxDelayMs, "DuplicateMaxDelayMs cannot be negative.");

        _options = options;
        _rngState = ((ulong)(uint)options.Seed) + 0x9E3779B97F4A7C15UL;
    }

    public IReadOnlyList<ScheduledPacket<T>> Simulate<T>(IReadOnlyList<(int SendTimeMs, T Payload)> packets)
    {
        ArgumentNullException.ThrowIfNull(packets);

        var delivered = new List<ScheduledPacket<T>>(packets.Count);
        for (int i = 0; i < packets.Count; i++)
        {
            (int sendTimeMs, T payload) = packets[i];
            double lossDraw = NextUnitDouble();
            int jitterDraw = NextInt(_options.JitterMs + 1);
            double reorderDraw = NextUnitDouble();
            int reorderDelay = _options.ReorderMaxDelayMs > 0 ? NextInt(1, _options.ReorderMaxDelayMs + 1) : 0;
            double dupDraw = NextUnitDouble();
            int dupDelay = NextInt(_options.DuplicateMaxDelayMs + 1);

            if (lossDraw < _options.LossRate)
                continue;

            int deliveryMs = sendTimeMs + _options.BaseDelayMs + jitterDraw;
            if (reorderDraw < _options.ReorderRate)
                deliveryMs += reorderDelay;

            delivered.Add(new ScheduledPacket<T>(deliveryMs, i, false, payload));

            if (dupDraw < _options.DuplicateRate)
                delivered.Add(new ScheduledPacket<T>(deliveryMs + dupDelay, i, true, payload));
        }

        delivered.Sort(static (a, b) =>
        {
            int timeCmp = a.DeliveryTimeMs.CompareTo(b.DeliveryTimeMs);
            if (timeCmp != 0)
                return timeCmp;

            int idxCmp = a.SendIndex.CompareTo(b.SendIndex);
            return idxCmp != 0 ? idxCmp : a.IsDuplicate.CompareTo(b.IsDuplicate);
        });

        return delivered;
    }

    private ulong NextUInt64()
    {
        _rngState += 0x9E3779B97F4A7C15UL;
        ulong z = _rngState;
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9UL;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBUL;
        return z ^ (z >> 31);
    }

    private double NextUnitDouble() => (NextUInt64() >> 11) * (1.0 / (1UL << 53));

    private int NextInt(int maxExclusive) =>
        maxExclusive <= 1 ? 0 : (int)(NextUInt64() % (uint)maxExclusive);

    private int NextInt(int minInclusive, int maxExclusive) =>
        maxExclusive <= minInclusive ? minInclusive : minInclusive + NextInt(maxExclusive - minInclusive);

    private static void ValidateRate(double rate, string name)
    {
        if (double.IsNaN(rate) || rate < 0.0 || rate > 1.0)
            throw new ArgumentOutOfRangeException(name, rate, "Rate must be within [0, 1].");
    }
}
