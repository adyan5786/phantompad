namespace PhantomPad.Core.Pad;

public sealed record StateReceiverOptions
{
    public int TapHoldMs { get; init; } = 30;

    public int WatchdogMs { get; init; } = 250;
}
