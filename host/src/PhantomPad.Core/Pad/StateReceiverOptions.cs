namespace PhantomPad.Core.Pad;

public sealed record StateReceiverOptions
{
    public int TapHoldMs { get; init; } = PhantomPadDefaults.TapHoldMs;

    public int WatchdogMs { get; init; } = PhantomPadDefaults.WatchdogMs;
}
